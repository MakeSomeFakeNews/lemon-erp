#!/usr/bin/env python3
"""Generate a separate initialization file for an EMPTY database. Never connect to a database."""
import argparse
from pathlib import Path
import re


def generate(source, code):
    if not re.fullmatch("[A-Z]{3}", code):
        raise ValueError("Expected a three-letter uppercase currency code")
    start = source.index("INSERT INTO fin_currency (")
    end = source.index(";", start)
    seed = source[start:end]
    pattern = re.compile(r"(?m)^\('([A-Z]{3})', '[^']+', '[^']+', ([01]), 1, ")
    entries = list(pattern.finditer(seed))
    if sum(m[2] == "1" for m in entries) != 1:
        raise ValueError("Unexpected currency seed format")
    def choose(match):
        return match[0].replace(", " + match[2] + ", 1, ", ", " + str(int(match[1] == code)) + ", 1, ")
    seed = pattern.sub(choose, seed)
    if not any(m[1] == code for m in entries):
        seed += f",\n('{code}', '{code}', '{code}', 1, 1, {len(entries)+1}, NOW(), NOW())"
    result = source[:start] + seed + source[end:]
    return result.replace("DEFAULT 'CNY'", f"DEFAULT '{code}'")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("currency")
    parser.add_argument("output", type=Path, help="new file, never an existing file")
    args = parser.parse_args()
    source = Path(__file__).resolve().parents[1] / "sql/init.sql"
    sql = generate(source.read_text(encoding="utf-8"), args.currency)
    with args.output.open("x", encoding="utf-8") as out:
        out.write("-- EMPTY DATABASE ONLY. Drops existing tables.\n" + sql)


if __name__ == "__main__":
    main()
