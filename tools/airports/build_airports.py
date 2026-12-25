#!/usr/bin/env python3
"""Builds (gzip data; named .dat because Android build tools drop .gz assets) app/src/main/assets/airports.dat from OurAirports' airports.csv (public domain).

Get the source from https://github.com/davidmegginson/ourairports-data (airports.csv), then:
    python3 tools/airports/build_airports.py airports.csv app/src/main/assets/airports.dat
Keeps open airports, heliports and seaplane bases; drops closed ones and balloonports.
Row: ident, kind (L large, M medium, S small, H heliport, W seaplane base), lat, lon, elevation ft (blank if unknown), country, name.
"""
import csv, datetime, gzip, sys

KINDS = {"large_airport": "L", "medium_airport": "M", "small_airport": "S", "heliport": "H", "seaplane_base": "W"}

def clean(s):
    return " ".join(s.replace("\t", " ").split())

def main(src, dst):
    rows = []
    with open(src, encoding="utf-8") as f:
        for r in csv.DictReader(f):
            k = KINDS.get(r["type"])
            if not k:
                continue
            try:
                lat, lon = float(r["latitude_deg"]), float(r["longitude_deg"])
            except ValueError:
                continue
            elev = r["elevation_ft"].strip()
            try:
                elev = str(int(round(float(elev)))) if elev else ""
            except ValueError:
                elev = ""
            ident = clean(r["icao_code"] or r["gps_code"] or r["local_code"] or r["ident"])
            rows.append("\t".join([ident, k, f"{lat:.5f}", f"{lon:.5f}", elev, clean(r["iso_country"]), clean(r["name"])[:60]]))
    rows.sort()
    today = datetime.date.today().isoformat()
    with gzip.open(dst, "wt", encoding="utf-8", compresslevel=9) as out:
        out.write("#source=OurAirports (ourairports.com), public domain\n")
        out.write(f"#date={today}\n")
        out.write("\n".join(rows) + "\n")
    print(len(rows), "airports written to", dst)

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
