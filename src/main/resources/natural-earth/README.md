# Natural Earth base maps

`render_map` draws on Natural Earth (version 5.1.2, public domain, https://www.naturalearthdata.com/about/terms-of-use/;
the maps credit it anyway):

| File | Used for | Content |
|---|---|---|
| `ne-110m.json` | continents and the world | 1:110m land, lakes, land borders between countries |
| `ne-50m.json` | regional maps, up to about 60 degrees across | 1:50m land, lakes, land borders |

Each file is `{"source": ..., "land": [ring, ...], "lakes": [ring, ...], "borders": [line, ...]}`, each ring or line a
list of `[lon, lat]` pairs, rounded to 0.01 degrees (about 1 km). Polygon rings are oriented for a non-zero fill:
outer rings counter-clockwise, holes (islands in lakes, lakes in islands) clockwise. Identical rings appear once:
Natural Earth 1:50m has seven lakes twice (Lake Volta, Lake Mead, Fort Peck, ...).

Rebuild with `scripts/natural-earth.py <download dir> src/main/resources/natural-earth`, after downloading
`ne_<scale>_land`, `ne_<scale>_lakes` and `ne_<scale>_admin_0_boundary_lines_land` (scales 110m and 50m) as GeoJSON
from https://github.com/nvkelso/natural-earth-vector (tag v5.1.2, folder `geojson/`).
