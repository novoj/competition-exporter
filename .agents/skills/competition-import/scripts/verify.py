#!/usr/bin/env python3
"""Compares spreadsheet backups taken before and after an import.

Usage: verify.py BEFORE.json AFTER.json "d.m.yyyy" [--rename "OLD=NEW" ...]
Exit code 1 means an unexpected difference, a missing formula or an error cell.
"""
import argparse
import json
import sys

parser = argparse.ArgumentParser()
parser.add_argument("before")
parser.add_argument("after")
parser.add_argument("date", help="competition date as written in the column header")
parser.add_argument("--rename", action="append", default=[])
args = parser.parse_args()
renames = dict(r.split("=", 1) for r in args.rename)


def load(path):
    with open(path, encoding="utf-8") as handle:
        return {s["properties"]["title"]: s for s in json.load(handle)["sheets"]}


def text(cells, index):
    return cells[index].get("formattedValue", "") if index < len(cells) else ""


def table(rows, first):
    result = {}
    for row in rows[first:]:
        cells = row.get("values", [])
        name = text(cells, 0)
        if name:
            result[renames.get(name, name)] = cells
    return result


before, after = load(args.before), load(args.after)
problems, new_values = [], []
if before.keys() != after.keys():
    problems.append(f"sheets differ: {before.keys() ^ after.keys()}")
for title, sheet in after.items():
    rows = sheet["data"][0].get("rowData", [])
    for row in rows:
        for cell in row.get("values", []):
            if cell.get("formattedValue", "").startswith("#"):
                problems.append(f"error cell on {title}: {cell['formattedValue']}")
    discipline = title.startswith("⏲")
    if not (discipline or title.endswith("Docházka")) or title not in before:
        continue
    first = 2 if discipline else 3
    old_table = table(before[title]["data"][0].get("rowData", []), first)
    new_table = table(rows, first)
    if old_table.keys() != new_table.keys():
        problems.append(f"names differ on {title}: {old_table.keys() ^ new_table.keys()}")
    header = rows[1].get("values", []) if discipline else []
    columns = {i for i in range(len(header)) if text(header, i).endswith("\n" + args.date)}
    for name, cells in new_table.items():
        old = old_table.get(name, [])
        for i in range(1, max(len(cells), len(old))):
            was, now = text(old, i), text(cells, i)
            if was == now:
                continue
            if discipline and i == 1:
                print(f"BEST {name} {title}: {was or '-'} -> {now}")
            elif discipline and i in columns and not was:
                new_values.append((name, title, now))
            elif discipline:
                problems.append(f"changed {title} {name} column {i + 1}: {was!r} -> {now!r}")
            else:
                print(f"ATTENDANCE {name} column {i + 1}: {was!r} -> {now!r}")
        if discipline and (len(cells) < 2 or "formulaValue" not in cells[1].get("userEnteredValue", {})):
            problems.append(f"missing best-time formula on {title}: {name}")
    # The personal-best highlight must cover every data row of the competition column.
    for column in columns:
        for index in range(2, 2 + len(new_table)):
            covered = any(
                g.get("startRowIndex", 0) <= index < g.get("endRowIndex", 10**9)
                and g.get("startColumnIndex", 0) <= column < g.get("endColumnIndex", 10**9)
                for rule in sheet.get("conditionalFormats", []) for g in rule["ranges"])
            if not covered:
                problems.append(f"no highlight rule on {title} column {column + 1} row {index + 1}")
                break

for value in sorted(new_values):
    print("NEW", *value, sep=" | ")
print(f"New values: {len(new_values)}")
print("Problems:" if problems else "No problems.")
for problem in problems:
    print("  " + problem)
sys.exit(1 if problems else 0)
