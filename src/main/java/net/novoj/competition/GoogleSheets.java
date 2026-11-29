package net.novoj.competition;

import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal Sheets API client. The service account is shared on one spreadsheet only. */
final class GoogleSheets implements SheetsSynchronizer.Store, AutoCloseable {
    private static final String SCOPE = "https://www.googleapis.com/auth/spreadsheets";
    private final String baseUrl;
    private final ServiceAccountCredentials credentials;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final Map<String, Integer> sheetIds = new LinkedHashMap<>();
    private final Map<String, List<String>> formulaSeeds = new LinkedHashMap<>();
    /** Zero-based column of the first of the two summary formulas in attendance row 4; they move when trainings are added. */
    private int attendanceFormulaColumn;

    GoogleSheets(String spreadsheetId, Path credentialsPath) throws IOException {
        if (!spreadsheetId.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid spreadsheet ID");
        }
        baseUrl = "https://sheets.googleapis.com/v4/spreadsheets/" + spreadsheetId;
        try (InputStream input = Files.newInputStream(credentialsPath)) {
            credentials = (ServiceAccountCredentials) ServiceAccountCredentials.fromStream(input).createScoped(List.of(SCOPE));
        }
    }

    @Override
    public Map<String, SheetsSynchronizer.Sheet> read() throws IOException {
        JsonObject metadata = request("GET", baseUrl + "?fields=sheets(properties(sheetId,title,gridProperties(rowCount,columnCount)))", null);
        Map<String, SheetsSynchronizer.Sheet> sheets = new LinkedHashMap<>();
        for (JsonElement element : metadata.getAsJsonArray("sheets")) {
            JsonObject properties = element.getAsJsonObject().getAsJsonObject("properties");
            String title = properties.get("title").getAsString();
            int id = properties.get("sheetId").getAsInt();
            sheetIds.put(title, id);
            JsonObject grid = properties.getAsJsonObject("gridProperties");
            int rowCount = grid.get("rowCount").getAsInt();
            int columnCount = grid.get("columnCount").getAsInt();
            String range = "'" + title.replace("'", "''") + "'";
            JsonObject values = request("GET", baseUrl + "/values/" + encode(range)
                + "?valueRenderOption=FORMATTED_VALUE", null);
            List<List<String>> rows = new ArrayList<>();
            if (values.has("values")) {
                for (JsonElement row : values.getAsJsonArray("values")) {
                    List<String> cells = new ArrayList<>();
                    for (JsonElement cell : row.getAsJsonArray()) cells.add(cell.getAsString());
                    rows.add(cells);
                }
            }
            sheets.put(title, new SheetsSynchronizer.Sheet(id, rowCount, columnCount, rows));
        }
        readFormulaSeeds(sheets);
        return sheets;
    }

    private void readFormulaSeeds(Map<String, SheetsSynchronizer.Sheet> sheets) throws IOException {
        formulaSeeds.clear();
        List<String> titles = new ArrayList<>();
        StringBuilder url = new StringBuilder(baseUrl + "/values:batchGet?valueRenderOption=FORMULA");
        for (String title : sheets.keySet()) {
            if (!title.equals(SheetsSynchronizer.ATTENDANCE)
                && !title.startsWith(SheetsSynchronizer.DISCIPLINE_PREFIX)) continue;
            titles.add(title);
            String range = "'" + title.replace("'", "''") + "'!"
                + (title.equals(SheetsSynchronizer.ATTENDANCE) ? "A4:ZZ4" : "B3");
            url.append("&ranges=").append(encode(range));
        }
        JsonArray ranges = request("GET", url.toString(), null).getAsJsonArray("valueRanges");
        for (int i = 0; i < titles.size(); i++) {
            JsonObject valueRange = ranges.get(i).getAsJsonObject();
            if (!valueRange.has("values")) throw new IOException("Missing formula on " + titles.get(i));
            JsonArray values = valueRange.getAsJsonArray("values").get(0).getAsJsonArray();
            List<String> formulas;
            if (titles.get(i).equals(SheetsSynchronizer.ATTENDANCE)) {
                formulas = readAttendanceFormulas(values);
            } else {
                formulas = new ArrayList<>();
                for (JsonElement value : values) formulas.add(value.getAsString());
            }
            int expected = titles.get(i).equals(SheetsSynchronizer.ATTENDANCE) ? 2 : 1;
            if (formulas.size() != expected || formulas.stream().anyMatch(f -> !f.startsWith("="))) {
                throw new IOException("Unexpected formula on " + titles.get(i));
            }
            formulaSeeds.put(titles.get(i), formulas);
        }
    }

    /** Picks the adjacent summary formulas out of attendance row 4 and remembers where they start. */
    private List<String> readAttendanceFormulas(JsonArray row) throws IOException {
        List<String> formulas = new ArrayList<>();
        int first = -1;
        for (int column = 0; column < row.size(); column++) {
            String value = row.get(column).getAsString();
            if (!value.startsWith("=")) continue;
            if (first < 0) first = column;
            if (column != first + formulas.size()) {
                throw new IOException("Unexpected formula on " + SheetsSynchronizer.ATTENDANCE);
            }
            formulas.add(value);
        }
        attendanceFormulaColumn = first;
        return formulas;
    }

    @Override
    public void prepare(List<SheetsSynchronizer.Layout> layouts,
                        Map<String, SheetsSynchronizer.Sheet> current) throws IOException {
        JsonArray requests = new JsonArray();
        int nextId = current.values().stream().mapToInt(SheetsSynchronizer.Sheet::id).max().orElse(0) + 1;
        String template = current.keySet().stream().filter(s -> s.startsWith(SheetsSynchronizer.DISCIPLINE_PREFIX))
            .findFirst().orElse(null);
        if (template == null && layouts.stream().anyMatch(SheetsSynchronizer.Layout::create)) {
            throw new IOException("Cannot create a discipline without an existing discipline template");
        }
        for (var layout : layouts) {
            String title = layout.title();
            var existing = current.get(title);
            if (existing == null) {
                JsonObject grid = new JsonObject();
                grid.addProperty("rowCount", Math.max(100, layout.finalCount() + layout.firstDataRow()));
                grid.addProperty("columnCount", Math.max(26, layout.requiredColumns()));
                JsonObject properties = new JsonObject();
                properties.add("gridProperties", grid);
                properties.addProperty("title", title);
                properties.addProperty("sheetId", nextId);
                sheetIds.put(title, nextId++);
                JsonObject add = new JsonObject();
                add.add("properties", properties);
                JsonObject request = new JsonObject();
                request.add("addSheet", add);
                requests.add(request);
            } else {
                for (int i = layout.deleteRows().size() - 1; i >= 0; i--) {
                    int zeroBased = layout.deleteRows().get(i) - 1;
                    JsonObject range = new JsonObject();
                    range.addProperty("sheetId", existing.id());
                    range.addProperty("dimension", "ROWS");
                    range.addProperty("startIndex", zeroBased);
                    range.addProperty("endIndex", zeroBased + 1);
                    JsonObject delete = new JsonObject();
                    delete.add("range", range);
                    JsonObject request = new JsonObject();
                    request.add("deleteDimension", delete);
                    requests.add(request);
                }
                int remainingGridRows = existing.rowCount() - layout.deleteRows().size();
                int neededRows = layout.firstDataRow() - 1 + layout.finalCount();
                if (neededRows <= remainingGridRows && layout.requiredColumns() <= existing.columnCount()) continue;
                JsonObject grid = new JsonObject();
                grid.addProperty("rowCount", Math.max(neededRows, remainingGridRows));
                grid.addProperty("columnCount", Math.max(layout.requiredColumns(), existing.columnCount()));
                JsonObject properties = new JsonObject();
                properties.add("gridProperties", grid);
                properties.addProperty("sheetId", existing.id());
                JsonObject update = new JsonObject();
                update.add("properties", properties);
                update.addProperty("fields", "gridProperties.rowCount,gridProperties.columnCount");
                JsonObject request = new JsonObject();
                request.add("updateSheetProperties", update);
                requests.add(request);
            }
        }
        for (var layout : layouts) {
            if (layout.create() && template != null) {
                int id = sheetIds.get(layout.title());
                int sourceId = sheetIds.get(template);
                // A newly created discipline needs the workbook's header styles as well as its data-row style.
                requests.add(copyPaste(sourceId, 0, 0, 26, id, 0, 1, "PASTE_FORMAT"));
                requests.add(copyPaste(sourceId, 1, 0, 26, id, 1, 2, "PASTE_FORMAT"));
            }
            if (layout.addNames().isEmpty()) continue;
            int id = sheetIds.get(layout.title());
            int start = layout.firstDataRow() - 1 + layout.existingCount() - layout.deleteRows().size();
            int end = start + layout.addNames().size();
            String source = layout.create() ? template : layout.title();
            if (source == null) continue;
            int sourceId = sheetIds.get(source);
            int sourceRow = layout.create() ? 2 : layout.firstDataRow() - 1;
            int copyColumns = layout.create() ? Math.min(layout.requiredColumns(), 26) : layout.requiredColumns();
            requests.add(copyPaste(sourceId, sourceRow, 0, copyColumns,
                id, start, end, "PASTE_FORMAT"));
            if (layout.title().equals(SheetsSynchronizer.ATTENDANCE)) {
                requests.add(copyPaste(sourceId, sourceRow, 0, layout.requiredColumns(),
                    id, start, end, "PASTE_DATA_VALIDATION"));
            }
        }
        if (!requests.isEmpty()) {
            JsonObject body = new JsonObject();
            body.add("requests", requests);
            request("POST", baseUrl + ":batchUpdate", body);
        }
    }

    @Override
    public void finish(List<SheetsSynchronizer.Layout> layouts) throws IOException {
        JsonArray sortRequests = new JsonArray();
        JsonArray formulaCopies = new JsonArray();
        JsonArray formatRequests = new JsonArray();
        String template = layouts.stream().filter(l -> l.title().startsWith(SheetsSynchronizer.DISCIPLINE_PREFIX)
            && !l.create()).map(SheetsSynchronizer.Layout::title).findFirst().orElse(null);
        JsonArray highlightRanges = readHighlightRanges();
        for (var layout : layouts) {
            int id = sheetIds.get(layout.title());
            int start = layout.firstDataRow() - 1;
            int end = start + layout.finalCount();
            if (layout.finalCount() < 1) continue;
            JsonObject range = gridRange(id, start, end, 0, layout.requiredColumns());
            JsonObject spec = new JsonObject();
            spec.addProperty("dimensionIndex", 0);
            spec.addProperty("sortOrder", "ASCENDING");
            JsonArray specs = new JsonArray();
            specs.add(spec);
            JsonObject sort = new JsonObject();
            sort.add("range", range);
            sort.add("sortSpecs", specs);
            JsonObject request = new JsonObject();
            request.add("sortRange", sort);
            sortRequests.add(request);

            if (layout.title().equals(SheetsSynchronizer.ATTENDANCE)) {
                if (end > start + 1)
                    formulaCopies.add(copyPaste(id, start, attendanceFormulaColumn, attendanceFormulaColumn + 2, id, start + 1, end, "PASTE_FORMULA"));
            } else {
                int sourceId = layout.create() && template != null ? sheetIds.get(template) : id;
                int destinationStart = sourceId == id ? start + 1 : start;
                if (end > destinationStart)
                    formulaCopies.add(copyPaste(sourceId, start, 1, 2, id, destinationStart, end, "PASTE_FORMULA"));
            }
            if (layout.competitionColumn() > 0) {
                int column = layout.competitionColumn() - 1;
                formatRequests.add(competitionFormat(id, 1, 2, column, true));
                formatRequests.add(competitionFormat(id, start, end, column, false));
                // The personal-best highlight is a rule with a fixed range, so a new column may lie outside it.
                if (column > 2 && !highlightCovers(highlightRanges, id, start, column)) {
                    formatRequests.add(copyToNextColumn(id, start, end, column - 1,
                        "PASTE_CONDITIONAL_FORMATTING"));
                }
            }
        }
        if (!sortRequests.isEmpty()) {
            JsonObject body = new JsonObject();
            body.add("requests", sortRequests);
            request("POST", baseUrl + ":batchUpdate", body);
        }
        writeFormulaSeeds(layouts, template);
        if (!formulaCopies.isEmpty()) {
            JsonObject body = new JsonObject();
            body.add("requests", formulaCopies);
            request("POST", baseUrl + ":batchUpdate", body);
        }
        if (!formatRequests.isEmpty()) {
            JsonObject body = new JsonObject();
            body.add("requests", formatRequests);
            request("POST", baseUrl + ":batchUpdate", body);
        }
    }

    /** Ranges of all conditional-format rules, as grid ranges carrying their sheetId. */
    private JsonArray readHighlightRanges() throws IOException {
        JsonArray all = new JsonArray();
        JsonObject metadata = request("GET", baseUrl + "?fields=sheets(conditionalFormats(ranges))", null);
        for (JsonElement sheet : metadata.getAsJsonArray("sheets")) {
            JsonObject object = sheet.getAsJsonObject();
            if (!object.has("conditionalFormats")) continue;
            for (JsonElement rule : object.getAsJsonArray("conditionalFormats")) {
                for (JsonElement range : rule.getAsJsonObject().getAsJsonArray("ranges")) all.add(range);
            }
        }
        return all;
    }

    private static boolean highlightCovers(JsonArray ranges, int sheetId, int row, int column) {
        for (JsonElement element : ranges) {
            JsonObject range = element.getAsJsonObject();
            if (range.has("sheetId") ? range.get("sheetId").getAsInt() != sheetId : sheetId != 0) continue;
            if (row >= bound(range, "startRowIndex", 0) && row < bound(range, "endRowIndex", Integer.MAX_VALUE)
                && column >= bound(range, "startColumnIndex", 0)
                && column < bound(range, "endColumnIndex", Integer.MAX_VALUE)) return true;
        }
        return false;
    }

    private static int bound(JsonObject range, String key, int fallback) {
        return range.has(key) ? range.get(key).getAsInt() : fallback;
    }

    private static JsonObject competitionFormat(int sheetId, int startRow, int endRow,
                                                int column, boolean header) {
        JsonObject format = new JsonObject();
        format.addProperty("horizontalAlignment", "CENTER");
        format.addProperty("verticalAlignment", "MIDDLE");
        if (header) {
            JsonObject textFormat = new JsonObject();
            textFormat.addProperty("bold", true);
            format.add("textFormat", textFormat);
            format.addProperty("wrapStrategy", "WRAP");
        }
        JsonObject cell = new JsonObject();
        cell.add("userEnteredFormat", format);
        JsonObject repeat = new JsonObject();
        repeat.add("range", gridRange(sheetId, startRow, endRow, column, column + 1));
        repeat.add("cell", cell);
        repeat.addProperty("fields", header
            ? "userEnteredFormat.horizontalAlignment,userEnteredFormat.verticalAlignment,userEnteredFormat.textFormat.bold,userEnteredFormat.wrapStrategy"
            : "userEnteredFormat.horizontalAlignment,userEnteredFormat.verticalAlignment");
        JsonObject request = new JsonObject();
        request.add("repeatCell", repeat);
        return request;
    }

    private void writeFormulaSeeds(List<SheetsSynchronizer.Layout> layouts, String template) throws IOException {
        JsonArray data = new JsonArray();
        for (var layout : layouts) {
            if (layout.finalCount() < 1) continue;
            String source = layout.create() ? template : layout.title();
            if (source == null) continue;
            List<String> formulas = formulaSeeds.get(source);
            if (formulas == null) throw new IOException("Missing formula template for " + source);
            JsonArray row = new JsonArray();
            for (String formula : formulas) row.add(formula);
            JsonArray values = new JsonArray();
            values.add(row);
            JsonObject range = new JsonObject();
            range.addProperty("range", "'" + layout.title().replace("'", "''") + "'!"
                + (layout.title().equals(SheetsSynchronizer.ATTENDANCE)
                    ? column(attendanceFormulaColumn + 1) + "4:" + column(attendanceFormulaColumn + 2) + "4" : "B3"));
            range.add("values", values);
            data.add(range);
        }
        if (data.isEmpty()) return;
        JsonObject body = new JsonObject();
        body.addProperty("valueInputOption", "USER_ENTERED");
        body.add("data", data);
        request("POST", baseUrl + "/values:batchUpdate", body);
    }

    private static JsonObject copyPaste(int sourceId, int sourceRow, int startColumn, int endColumn,
                                        int destinationId, int startRow, int endRow, String pasteType) {
        JsonObject copy = new JsonObject();
        copy.add("source", gridRange(sourceId, sourceRow, sourceRow + 1, startColumn, endColumn));
        copy.add("destination", gridRange(destinationId, startRow, endRow, startColumn, endColumn));
        copy.addProperty("pasteType", pasteType);
        JsonObject request = new JsonObject();
        request.add("copyPaste", copy);
        return request;
    }

    /** Copies the data rows of one column into the column right of it. */
    private static JsonObject copyToNextColumn(int sheetId, int startRow, int endRow, int sourceColumn, String pasteType) {
        JsonObject copy = new JsonObject();
        copy.add("source", gridRange(sheetId, startRow, endRow, sourceColumn, sourceColumn + 1));
        copy.add("destination", gridRange(sheetId, startRow, endRow, sourceColumn + 1, sourceColumn + 2));
        copy.addProperty("pasteType", pasteType);
        JsonObject request = new JsonObject();
        request.add("copyPaste", copy);
        return request;
    }

    private static JsonObject gridRange(int sheetId, int startRow, int endRow,
                                        int startColumn, int endColumn) {
        JsonObject range = new JsonObject();
        range.addProperty("sheetId", sheetId);
        range.addProperty("startRowIndex", startRow);
        range.addProperty("endRowIndex", endRow);
        range.addProperty("startColumnIndex", startColumn);
        range.addProperty("endColumnIndex", endColumn);
        return range;
    }

    @Override
    public void write(List<SheetsSynchronizer.Cell> cells) throws IOException {
        if (cells.isEmpty()) return;
        JsonArray data = new JsonArray();
        for (var cell : cells) {
            JsonObject valueRange = new JsonObject();
            valueRange.addProperty("range", "'" + cell.sheet().replace("'", "''") + "'!"
                + column(cell.column()) + cell.row());
            JsonArray row = new JsonArray();
            row.add(cell.value());
            JsonArray values = new JsonArray();
            values.add(row);
            valueRange.add("values", values);
            data.add(valueRange);
        }
        JsonObject body = new JsonObject();
        body.addProperty("valueInputOption", "RAW");
        body.add("data", data);
        request("POST", baseUrl + "/values:batchUpdate", body);
    }

    static String column(int oneBased) {
        StringBuilder result = new StringBuilder();
        for (int n = oneBased; n > 0; n = (n - 1) / 26) {
            result.insert(0, (char) ('A' + (n - 1) % 26));
        }
        return result.toString();
    }

    private JsonObject request(String method, String url, JsonObject body) throws IOException {
        credentials.refreshIfExpired();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(60))
            .header("Authorization", "Bearer " + credentials.getAccessToken().getTokenValue());
        if (body == null) builder.GET();
        else builder.header("Content-Type", "application/json; charset=UTF-8")
            .method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        try {
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                throw new IOException("Sheets API HTTP " + response.statusCode() + ": " + response.body());
            }
            return JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while calling Sheets API", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override public void close() { }
}
