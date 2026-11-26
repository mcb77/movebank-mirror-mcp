#!/usr/bin/env python3
"""Build the bundled base maps (src/main/resources/natural-earth/ne-<scale>.json) from Natural Earth GeoJSON.

Usage: python3 scripts/natural-earth.py <dir with the downloaded GeoJSON> <output dir>

Needs, per scale (110m, 50m), from https://github.com/nvkelso/natural-earth-vector (tag v5.1.2, folder geojson/):
ne_<scale>_land.geojson, ne_<scale>_lakes.geojson, ne_<scale>_admin_0_boundary_lines_land.geojson.

For polygons (land, lakes) every outer ring is written counter-clockwise and every hole (an island in a lake, a lake
in an island) clockwise, in lon/lat; the renderer fills with the non-zero rule, so overlapping rings join instead of
cancelling out. Identical rings are written once: Natural Earth 1:50m has seven lakes twice (Lake Volta, Lake Mead,
Fort Peck, ...), which an even-odd fill turned into land. Coordinates are rounded to 0.01 degrees.
"""
import json
import os
import sys

SCALES = ("110m", "50m")


def rounded(ring):
    pts = []
    for lon, lat in ring:
        p = [round(lon, 2), round(lat, 2)]
        if not pts or pts[-1] != p:
            pts.append(p)
    return pts


def signed_area(ring):
    return sum(ring[i][0] * ring[(i + 1) % len(ring)][1] - ring[(i + 1) % len(ring)][0] * ring[i][1]
               for i in range(len(ring))) / 2


def oriented(ring, ccw):
    return ring if (signed_area(ring) > 0) == ccw else list(reversed(ring))


def polygons(path):
    out, seen, dropped = [], set(), 0
    for ft in json.load(open(path))["features"]:
        g = ft["geometry"]
        polys = [g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"]
        for poly in polys:
            for k, ring in enumerate(poly):
                r = rounded(ring)
                if len(r) > 1 and r[0] == r[-1]:
                    r = r[:-1]
                if len(r) < 3:
                    continue
                r = oriented(r, ccw=(k == 0))
                key = json.dumps(r)
                if key in seen:
                    dropped += 1
                    continue
                seen.add(key)
                out.append(r)
    return out, dropped


def lines(path):
    out = []
    for ft in json.load(open(path))["features"]:
        g = ft["geometry"]
        for line in ([g["coordinates"]] if g["type"] == "LineString" else g["coordinates"]):
            r = rounded(line)
            if len(r) > 1:
                out.append(r)
    return out


def main(src, dst):
    for scale in SCALES:
        land, d1 = polygons(os.path.join(src, f"ne_{scale}_land.geojson"))
        lakes, d2 = polygons(os.path.join(src, f"ne_{scale}_lakes.geojson"))
        borders = lines(os.path.join(src, f"ne_{scale}_admin_0_boundary_lines_land.geojson"))
        out = {
            "source": f"Natural Earth 1:{scale}, version 5.1.2 (ne_{scale}_land, ne_{scale}_lakes, "
                      f"ne_{scale}_admin_0_boundary_lines_land); public domain; coordinates rounded to 0.01 degrees; "
                      "outer rings counter-clockwise, holes clockwise; duplicate rings removed",
            "land": land, "lakes": lakes, "borders": borders,
        }
        path = os.path.join(dst, f"ne-{scale}.json")
        with open(path, "w") as f:
            json.dump(out, f, separators=(",", ":"))
        print(f"{scale}: land {len(land)}, lakes {len(lakes)}, borders {len(borders)} rings/lines; "
              f"duplicates dropped {d1 + d2}; {os.path.getsize(path)} bytes")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
