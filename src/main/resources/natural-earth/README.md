# Natural Earth base map

`ne-110m.json` is the base map `render_map` draws on: the land polygons (`ne_110m_land`) and the land borders between
countries (`ne_110m_admin_0_boundary_lines_land`) of Natural Earth 1:110m, version 5.1.2, with coordinates rounded to
0.01 degrees. Natural Earth is in the public domain (https://www.naturalearthdata.com/about/terms-of-use/); the maps
credit it anyway ("Natural Earth" in the corner).

Rebuild: download the two GeoJSON files from https://github.com/nvkelso/natural-earth-vector (tag v5.1.2, folder
`geojson/`) and write `{"source": ..., "land": [ring, ...], "borders": [line, ...]}`, each ring or line a list of
`[lon, lat]` pairs.
