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
        return sheets;
    }

    @Override
    public void prepare(Map<String, SheetsSynchronizer.Dimensions> dimensions,
                        Map<String, SheetsSynchronizer.Sheet> current) throws IOException {
        JsonArray requests = new JsonArray();
        for (var entry : dimensions.entrySet()) {
            String title = entry.getKey();
            var needed = entry.getValue();
            var existing = current.get(title);
            JsonObject grid = new JsonObject();
            grid.addProperty("rowCount", Math.max(100, needed.rows()));
            grid.addProperty("columnCount", Math.max(26, needed.columns()));
            JsonObject properties = new JsonObject();
            properties.add("gridProperties", grid);
            if (existing == null) {
                properties.addProperty("title", title);
                JsonObject add = new JsonObject();
                add.add("properties", properties);
                JsonObject request = new JsonObject();
                request.add("addSheet", add);
                requests.add(request);
            } else if (needed.rows() > existing.rowCount() || needed.columns() > existing.columnCount()) {
                properties.addProperty("sheetId", existing.id());
                grid.addProperty("rowCount", Math.max(needed.rows(), existing.rowCount()));
                grid.addProperty("columnCount", Math.max(needed.columns(), existing.columnCount()));
                JsonObject update = new JsonObject();
                update.add("properties", properties);
                update.addProperty("fields", "gridProperties.rowCount,gridProperties.columnCount");
                JsonObject request = new JsonObject();
                request.add("updateSheetProperties", update);
                requests.add(request);
            }
        }
        if (!requests.isEmpty()) {
            JsonObject body = new JsonObject();
            body.add("requests", requests);
            request("POST", baseUrl + ":batchUpdate", body);
        }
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
