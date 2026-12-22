#!/usr/bin/env python3
"""Generate a SQL seed migration from public CC0 Wikidata statements."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import date
import json
from pathlib import Path
import re
import time
from urllib.parse import urlencode
from urllib.request import Request, urlopen

ENDPOINT = "https://query.wikidata.org/sparql"
# Explicit Wikidata IDs keep the demo watch histories present in each snapshot.
FEATURED = {
    "Q103569", "Q20382729", "Q184843", "Q132863", "Q25188", "Q13417189",
    "Q61448040", "Q170035", "Q483815", "Q155653", "Q163872", "Q47703",
    "Q127367", "Q83495", "Q171048",
}


def sparql(query):
    request = Request(
        ENDPOINT + "?" + urlencode({"query": query, "format": "json"}),
        headers={"User-Agent": "DiscoveryPortfolio/1.0 (CC0 film metadata sample)"},
    )
    for attempt in range(3):
        try:
            with urlopen(request, timeout=60) as response:
                return json.load(response)["results"]["bindings"]
        except OSError:
            if attempt == 2:
                raise
            time.sleep(2 ** attempt)


def entity_id(value):
    return value.rsplit("/", 1)[-1]


def details(ids):
    items = " ".join("wd:" + item for item in ids)
    return sparql(f"""
        SELECT ?item ?name ?description ?released ?genreName WHERE {{
          VALUES ?item {{ {items} }}
          ?item rdfs:label ?name .
          FILTER(LANG(?name) IN ("en", "mul"))
          OPTIONAL {{ ?item schema:description ?description . FILTER(LANG(?description) = "en") }}
          OPTIONAL {{ ?item wdt:P577 ?released }}
          OPTIONAL {{ ?item wdt:P136/rdfs:label ?genreName . FILTER(LANG(?genreName) = "en") }}
        }}
    """)


def literal(value):
    return "'" + value.replace("'", "''") + "'"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="path for the generated SQL migration")
    args = parser.parse_args()

    sample = sparql("""
        SELECT DISTINCT ?item WHERE {
          ?item wdt:P31 wd:Q11424; wdt:P495 wd:Q30; wdt:P57 ?director; wdt:P136 ?genre .
          ?article schema:about ?item; schema:isPartOf <https://en.wikipedia.org/> .
        } ORDER BY ?item LIMIT 2500
    """)
    ids = sorted(FEATURED | {entity_id(row["item"]["value"]) for row in sample})
    batches = [ids[start:start + 125] for start in range(0, len(ids), 125)]
    films = {}
    with ThreadPoolExecutor(max_workers=3) as pool:
        for rows in pool.map(details, batches):
            for row in rows:
                item_id = entity_id(row["item"]["value"])
                label = row["name"]
                description = row.get("description", {}).get("value", "")
                name, _, genres, years = films.setdefault(
                    item_id, (label["value"], description, set(), set())
                )
                if label["xml:lang"] == "en" and name != label["value"]:
                    films[item_id] = (label["value"], description, genres, years)
                if "genreName" in row:
                    genres.add(row["genreName"]["value"])
                release = row.get("released", {}).get("value", "")
                if re.match(r"^\d{4}-", release) and 1870 <= int(release[:4]) <= 2100:
                    years.add(int(release[:4]))

    if missing := FEATURED - films.keys():
        raise RuntimeError(f"Featured titles lack English or multilingual labels: {sorted(missing)}")

    header = (
        f"-- Wikidata structured data (CC0), retrieved {date.today().isoformat()}.\n"
        "-- Source and reproducibility details are in scripts/import_wikidata.py.\n"
        "INSERT INTO title (id, name, release_year, description, genres) VALUES\n"
    )
    values = []
    for item_id, (name, description, genres, years) in sorted(films.items()):
        year = str(min(years)) if years else "NULL"
        genre_array = ", ".join(map(literal, sorted(genres)))
        values.append(f"    ({literal(item_id)}, {literal(name)}, {year}, {literal(description)}, ARRAY[{genre_array}]::text[])")
    args.output.write_text(header + ",\n".join(values) + ";\n", encoding="utf-8")
    print(f"Wrote {len(values)} titles to {args.output}")


if __name__ == "__main__":
    main()
