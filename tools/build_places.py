#!/usr/bin/env python3
"""Build the offline places database for a region from an OpenStreetMap .osm.pbf extract.

Output: an SQLite file with one table `place` and an FTS4 index `place_fts` over every name
variant (name, name:en, name:ka, name:ru, int_name, old_name, alt_name, and a Latin transliteration
of Georgian names). The app opens this file read-only; the schema is versioned via PRAGMA user_version.

Usage: build_places.py region.osm.pbf out/places.sqlite
Requires: pyosmium (pip install osmium). Data: (c) OpenStreetMap contributors, ODbL 1.0.
"""
import sqlite3
import sys

import osmium

SCHEMA_VERSION = 1

# Settlement kinds, ordered by importance (lower rank = more important).
PLACE_RANK = {
    "city": 0, "town": 1, "village": 2, "suburb": 3, "hamlet": 4,
    "neighbourhood": 5, "quarter": 5, "isolated_dwelling": 6, "locality": 7,
}
# Selected natural / outdoor features useful as destinations.
NATURAL_KINDS = {"peak", "volcano", "saddle", "spring", "glacier", "cave_entrance"}
TOURISM_KINDS = {"alpine_hut", "wilderness_hut", "viewpoint", "camp_site"}

# National (2002) romanisation of Georgian Mkhedruli, used so Latin-script searches match
# villages that only carry a Georgian name in OSM.
KA_LATIN = {
    "ა": "a", "ბ": "b", "გ": "g", "დ": "d", "ე": "e", "ვ": "v", "ზ": "z", "თ": "t", "ი": "i",
    "კ": "k", "ლ": "l", "მ": "m", "ნ": "n", "ო": "o", "პ": "p", "ჟ": "zh", "რ": "r", "ს": "s",
    "ტ": "t", "უ": "u", "ფ": "p", "ქ": "k", "ღ": "gh", "ყ": "q", "შ": "sh", "ჩ": "ch", "ც": "ts",
    "ძ": "dz", "წ": "ts", "ჭ": "ch", "ხ": "kh", "ჯ": "j", "ჰ": "h",
}


def transliterate(text: str) -> str:
    return "".join(KA_LATIN.get(c, c) for c in text)


NAME_KEYS = ("name", "name:en", "name:ka", "name:ru", "int_name", "old_name", "alt_name", "official_name")


class Collector(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.rows = []

    def _kind(self, tags):
        place = tags.get("place")
        if place in PLACE_RANK:
            return place, PLACE_RANK[place]
        natural = tags.get("natural")
        if natural in NATURAL_KINDS:
            return natural, 8
        tourism = tags.get("tourism")
        if tourism in TOURISM_KINDS:
            return tourism, 9
        return None, None

    def _add(self, tags, lat, lon, osm_id):
        kind, rank = self._kind(tags)
        if kind is None:
            return
        names = {k: tags.get(k) for k in NAME_KEYS if tags.get(k)}
        if not names:
            return
        primary = names.get("name:en") or names.get("int_name") or names.get("name") or next(iter(names.values()))
        local = names.get("name:ka") or names.get("name")
        search = set(names.values())
        for v in list(search):
            t = transliterate(v)
            if t != v:
                search.add(t)
        ele = tags.get("ele")
        try:
            ele = float(ele.replace("m", "").strip()) if ele else None
        except ValueError:
            ele = None
        pop = tags.get("population")
        try:
            pop = int(pop.replace(",", "").replace(" ", "")) if pop else None
        except ValueError:
            pop = None
        self.rows.append((osm_id, primary, local, kind, rank, lat, lon, ele, pop, " | ".join(sorted(search))))

    def node(self, n):
        if n.location.valid():
            self._add(n.tags, n.location.lat, n.location.lon, f"n{n.id}")


def main():
    src, dst = sys.argv[1], sys.argv[2]
    c = Collector()
    c.apply_file(src)
    db = sqlite3.connect(dst)
    db.executescript(
        """
        DROP TABLE IF EXISTS place; DROP TABLE IF EXISTS place_fts; DROP TABLE IF EXISTS meta;
        CREATE TABLE place(
            id INTEGER PRIMARY KEY, osm_id TEXT NOT NULL, name TEXT NOT NULL, local_name TEXT,
            kind TEXT NOT NULL, rank INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL,
            ele REAL, population INTEGER, search TEXT NOT NULL);
        CREATE INDEX place_lat ON place(lat);
        CREATE INDEX place_lon ON place(lon);
        CREATE VIRTUAL TABLE place_fts USING fts4(search, tokenize=unicode61);
        CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
        """
    )
    for i, r in enumerate(c.rows, start=1):
        db.execute("INSERT INTO place VALUES(?,?,?,?,?,?,?,?,?,?,?)", (i, *r))
        db.execute("INSERT INTO place_fts(docid, search) VALUES(?,?)", (i, r[-1]))
    db.execute("INSERT INTO meta VALUES('source', ?)", (src.split("/")[-1],))
    db.execute("INSERT INTO meta VALUES('attribution', '© OpenStreetMap contributors (ODbL)')")
    db.execute(f"PRAGMA user_version={SCHEMA_VERSION}")
    db.commit()
    db.execute("VACUUM")
    db.close()
    kinds = {}
    for r in c.rows:
        kinds[r[3]] = kinds.get(r[3], 0) + 1
    print(f"{len(c.rows)} places -> {dst}: {kinds}")


if __name__ == "__main__":
    main()
