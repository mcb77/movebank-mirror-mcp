# movebank-mirror-mcp

An [MCP (Model Context Protocol)](https://modelcontextprotocol.io) server
that exposes a local Movebank mirror, written by
[`movebank-mirror`](https://github.com/mcb77/movebank-mirror), as
LLM-callable tools. Plug it into Claude Code, Claude Desktop, or any other
MCP-compatible client and ask natural-language questions about your
mirrored studies.

**Status:** v0.0.1 (released 2026-11-17) has 8 tools for single studies
and their event data. The next version, not yet released, adds an
in-memory index of all study metadata and four tools that answer
questions across studies (`mirror_overview`, `find_individuals`,
`count_by`, `render_map`). It also reworks `list_studies`, `search` and
`list_entities`.

---

## What you can do with it

A researcher with a local Movebank mirror plus Claude Code:

> "Show me studies about albatrosses in the Galápagos."  
> *(Claude calls `search("albatross Galapagos")` → study 2911040, Galapagos Albatrosses)*

> "What sensors does that study have?"  
> *(Claude calls `get_study(2911040)` → GPS and acceleration, 28 individuals)*

> "Download just the GPS data to /tmp/albatross-gps.csv."  
> *(Claude calls `summarize_events(...)` to check the size, then
> `download_events_to_file(...)` and tells you where the file is)*

> "What was being tracked in spring 2015?"  
> *(Claude calls `count_by(individuals, taxon, time_window=2015-03-01/2015-05-31)`
> → animals per taxon, and how many could not be checked because their
> tracking period is unknown)*

> "How did the tracked storks die, and where?"  
> *(Claude calls `count_by(individuals, mortality_type, taxon=Ciconia, fate=dead)` and
> `render_map(layers=deaths, taxon=Ciconia)` → counts plus a map of the
> mortality sites, with how many deaths have no recorded site)*

The LLM never sees millions of raw rows. It sees summaries and produces
files for you to analyse in polars, pandas or R.

---

## The 12 tools

| Tool                          | Purpose                                                            |
|-------------------------------|--------------------------------------------------------------------|
| `mirror_overview()`           | What's in the mirror: totals, top taxa, years, sensors, licenses, fate, sex |
| `list_studies(...)`           | Compact study rows; filters for taxon, sensor type, years, near a point, license, access; sorting |
| `search(query)`               | Words matched in name, taxa, PI, objective, citation, study sites, individuals' names |
| `get_study(study_id)`         | Full metadata for one study                                        |
| `list_entities(study_id, type, ...)` | individuals / deployments / tags / sensors, with filters (sex, taxon, fate, time window) |
| `find_individuals(...)`       | Animals across all studies: taxon, sex, life stage, fate, time window, near a tagging/death/birth site, events, span, kinship notes and inferred links, tag mass ratio |
| `count_by(entity, group_by, ...)` | Studies, individuals, deployments or tags counted by one or two dimensions (taxon, fate, manufacturer, year, ...), optionally within a time window |
| `render_map(...)`             | A map (PNG) of study locations, tagging, death or birth sites on a Natural Earth base map, returned as an image with a summary of what is on it |
| `list_sensor_types()`         | Global sensor-type catalog                                         |
| `summarize_events(...)`       | Row count, columns, extent, head/tail preview: *call before download* |
| `query_events(..., aggregations)` | Aggregations in one pass (count, bbox, min/max/mean of a column), returning only the results |
| `download_events_to_file(...)`| CSV file on disk; the LLM never sees raw rows                      |

Lists are paged: `{total, offset, returned, next_offset, items}`, 50 items by
default (`limit` up to 500). A page also ends early at a size budget (16 KB by
default), because MCP clients cut large results without telling the model;
it then says `size_limited: true`, and a note says how to page on (and, for
`find_individuals` with only filters `count_by` also has, that `count_by`
answers counts in one call). `count_by` lists fewer groups at the same budget
and counts the rest together in `other`; it has no paging. A bad argument or an unknown study is an MCP
error (`isError`) with a message saying what to change.

Three design rules: summaries by default, files on request (most Movebank
data is too big for an LLM's context); every number in an answer comes from
a tool, with its derivation stated; and no admin tools such as accepting
licenses or starting a sync, which stay outside the conversation.

---

## How derived values are worked out

Much of Movebank's metadata is sparse free text. The metadata tools derive
values from it by the rules below. Each tool's description repeats the
rules that apply to it, so the LLM can state them in its answer. Results
that depend on a sparse field also say how much they could not evaluate
(`excluded_not_evaluable`, `without_sort_value`, a "not recorded" group),
so an answer never looks more complete than it is.

- **Fate, never "alive".** No Movebank field records that an animal is
  alive. A deployment is `dead` when its end type is `dead` or
  `dead/fall-off`, or, for the animal's latest deployment only, when the
  animal has a mortality type (other than "unknown") or a mortality date;
  `dead_unclear` when that mortality type is "unknown" and nothing else
  says dead; `other_end` for any other recorded end type except "unknown"
  (removal, transmission end, ...); otherwise `unrecorded`. An animal's
  fate is the most informative of its own mortality fields and its
  deployments' fates (`dead` before `dead_unclear` before `other_end`).
- **Plausible timestamps.** First and last timestamps count only between
  1980 and today. Spans, year filters and time windows need both ends
  plausible; the rest is counted as not evaluable. A span is first to last
  record, not tracking effort, so it is reported together with the number
  of located events.
- **Time windows mean overlap.** An animal, deployment or study matches a
  time window when its first..last period overlaps it (for a study: its
  first..last deployed location). That is not proof of data inside the
  window.
- **Event counts are located events.** Movebank's counts cover located
  events within deployments, not acceleration or other non-location data.
- **"Near" says which point matched.** In `list_studies`, a study matches
  when its main location or any deployment's deploy-on, capture or
  deploy-off site lies within the radius; each hit reports the point and
  its distance, and `near_coverage` counts the deployments and studies
  without any location. In `find_individuals`, an animal matches by its
  tagging, death or birth site (`near_what`); animals without that site
  are counted as not evaluable. Locations of exactly 0/0 or out of range
  count as missing everywhere.
- **Tag-to-body-mass ratio.** Tag mass is the deployment's
  `tag_mass_total` (includes the harness) if set, else the tag's weight;
  animal mass is the deployment's `animal_mass`. There is no ratio when
  either is missing or zero, or when the ratio is above 50 % (a unit
  error, e.g. kg vs g).
- **Sex** is `f`, `m` or `unknown`; blank and "u" both count as unknown.
- **Manufacturers** are grouped by maker: case, punctuation and a
  trailing legal form (Inc, Ltd, GmbH, ...) are ignored, and an alias
  table joins typos and known abbreviations (ATS, CTT, BAS). Names it
  can't assign with confidence stay separate (e.g. "Microwave
  Technology", "likely Vectronic"). `count_by` with
  `group_by=manufacturer` alone lists the raw spellings each group merged.
  "None", "NA" and "unknown" count as not recorded.
- **Kinship links are inferred.** The kinship fields (parents, offspring,
  siblings, mates) are free text. A note token is linked to another animal
  of the same study when it equals that animal's local identifier, ring id
  or nickname (`match=exact`, ignoring case), or else when a token of 3+
  characters with a letter and a digit is one word of such a field
  (`match=word`). Tokens naming the animal itself or more than 3 animals
  are not linked; several candidates are alternatives, not several
  relatives. Links go one way, from the animal holding the note.
- **Multi-valued groups.** A study can have several taxa and sensor
  types, an animal several life stages, and studies, animals, deployments
  and tags several sensor types. `count_by` then counts the entity once
  per group, says `multi_valued: true`, and the group counts add up to
  more than `total`.

The metadata tools work from an index that is loaded in the background at
startup. A metadata call that arrives before the first load is done waits
up to 20 s, then gets an error saying the index is still loading. When the
index is older than 30 s, the next metadata call rescans the mirror and
waits for it; calls arriving during the rescan get the previous index. A
rescan re-reads only the study files that changed, and checks again which
studies have event data. `get_study`, `list_sensor_types` and the event
tools don't use the index.

---

## Architecture

```
   Claude Code / Claude Desktop / MCP Inspector
                    │
                    │ JSON-RPC over stdio   OR   HTTP/SSE
                    ▼
           movebank-mirror-mcp    ◄── this repo
                    │            ( subprocess per session
                    │              OR long-lived daemon
                    │              on 127.0.0.1:8090 )
                    │
                    │ in-process: movebank-mirror's MirrorReader,
                    │ plus an in-memory index of all study metadata
                    ▼
            movebank-mirror/      (file/folder structure)
```

`movebank-mirror-mcp` is a Spring Boot app using
[`spring-ai-starter-mcp-server`](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-server-boot-starter-docs.html)
for the MCP plumbing (JSON-RPC framing, tool registration, schema
emission). It reads the mirror directory directly with the `reader`
package of `movebank-mirror`, the same code
[`movebank-mirror-api`](https://github.com/mcb77/movebank-mirror-api)
serves its REST API from. So events come in Movebank's order with
Movebank's deployment assignment, and `download_events_to_file` writes the
same bytes the API would send. No server has to be running.

## Requirements

- JDK 21
- A mirror directory written by `movebank-mirror`, given in the
  `MOVEBANK_MIRROR_DIR` environment variable. Without it, every tool that
  reads the mirror answers with an error that says so.
- Optional: `MOVEBANK_MCP_OUTPUT_DIR`, where `render_map` also writes each map
  as a PNG (default: `<tmp>/movebank-mirror-mcp-<user>`, readable only by you;
  the newest 200 maps are kept). The base maps are Natural Earth (public
  domain), bundled in the jar: 1:110m for continents and the world, 1:50m
  for regional maps up to about 60 degrees across.
- Optional: `MOVEBANK_MIRROR_MCP_MAP_FILE=false` for clients that show the
  image themselves (e.g. agent-hub): `render_map` then writes no file and
  puts no path in its summary, so the model can't quote one. Default true:
  terminals and text-only models (pi) need the file.
- Optional: `MOVEBANK_MIRROR_MCP_PAGE_KB`, the size budget for one list
  result in KB (default 16, under pi's 20 KB cut; 0 = none). Empty means the
  default; anything but a whole number stops the server with a message.
- An MCP client (Claude Code, Claude Desktop, or MCP Inspector for
  development testing)

---

## Installing

Download `movebank-mirror-mcp-boot-<version>.tar` (or `.zip`) from the
[GitHub releases](https://github.com/mcb77/movebank-mirror-mcp/releases),
unpack it, and run `bin/movebank-mirror-mcp` (needs Java 21):

```bash
tar -xf movebank-mirror-mcp-boot-0.0.1.tar
./movebank-mirror-mcp-boot-0.0.1/bin/movebank-mirror-mcp --help
```

Register that `bin/movebank-mirror-mcp` with your MCP client as shown under
[Run modes](#run-modes).

## Building

```bash
./gradlew bootJar        # build/libs/movebank-mirror-mcp-<version>.jar
./gradlew test
./gradlew installDist    # build/install/movebank-mirror-mcp/bin/movebank-mirror-mcp
```

The dist archive is produced by `./gradlew bootDistTar bootDistZip`
under `build/distributions/`.

To build against a sibling `../movebank-mirror` checkout instead of the
published library, pass `-PlocalMovebankMirror` (or uncomment it in
`gradle.properties`).

## Testing the server during development

**1. `scripts/mcpc.py`: the inner loop.** Starts a fresh server (the
newer of the `./gradlew bootJar` jar and the `./gradlew installDist`
binary, printed at the start), does the MCP handshake, then runs one or
more tool calls against that one server. Each call's text is written to
`<outdir>/<n>.json` (`<n>.txt` when it isn't JSON, e.g. an error
message), each image (from `render_map`) to `<outdir>/<n>.png`, and the
server's log to `<outdir>/server.log`. One line per call gives the time
and sizes. The exit code is non-zero when a call fails. Starting the
server takes a few seconds; the calls themselves are usually fast.

```bash
./gradlew bootJar
export MOVEBANK_MIRROR_DIR=/var/lib/mvb
scripts/mcpc.py mirror_overview
scripts/mcpc.py search '{"query":"albatross Galapagos"}' get_study '{"study_id":2911040}'
scripts/mcpc.py --outdir /tmp/maps render_map '{"layers":"deaths","taxon":"Ciconia"}'
scripts/mcpc.py --calls calls.json     # [["count_by", {"entity": "studies", "group_by": "taxon"}], ...]
```

Without `--outdir`, results go to a new temporary directory, printed at the
start; a given `--outdir` must be new or empty, so no file from an earlier
run passes for a result. `--timeout` (default 600 s per call) covers slow
event queries; `scripts/mcpc.py --help` lists the other options.

**2. [MCP Inspector](https://github.com/modelcontextprotocol/inspector):
browser UI for click-around testing.** Useful for exploring tool schemas
visually, less useful for repeated calls.

```bash
npx @modelcontextprotocol/inspector ./build/install/movebank-mirror-mcp/bin/movebank-mirror-mcp --stdio
```

## Run modes

The same binary supports two transports, with the same tools. Pick by use
case.

### stdio: subprocess per client session

The standard MCP-client model. Claude Code (or Claude Desktop, or MCP
Inspector) starts the server as a subprocess when a session starts and
stops it when you exit. Nothing to manage, nothing left running.

```bash
./build/install/movebank-mirror-mcp/bin/movebank-mirror-mcp --stdio
# blocks reading JSON-RPC from stdin
```

The environment variable `MOVEBANK_MIRROR_MCP_STDIO=true` has the same
effect.

Register with Claude Code:

```bash
claude mcp add --scope user -e MOVEBANK_MIRROR_DIR=/var/lib/mvb movebank-mirror-mcp -- /absolute/path/to/movebank-mirror-mcp/build/install/movebank-mirror-mcp/bin/movebank-mirror-mcp --stdio
```

Trade-off: after a code change, Claude Code needs a new session to start
the new binary. Use [`scripts/mcpc.py`](scripts/mcpc.py) to test a change
without that.

### HTTP/SSE: long-lived daemon

Run movebank-mirror-mcp once; many MCP clients connect to it over the SSE
transport. One process, one JVM warm-up, one metadata index; code changes
take effect after a single server restart instead of one per client
session.

This is what you get if you launch the binary with no flag:

```bash
MOVEBANK_MIRROR_DIR=/var/lib/mvb ./build/install/movebank-mirror-mcp/bin/movebank-mirror-mcp
# listening on 127.0.0.1:8090, SSE endpoint at /sse
```

It binds to 127.0.0.1 by default. The MCP surface has no authentication,
so don't expose it externally without a reverse proxy that adds it.

Register with Claude Code:

```bash
claude mcp add --transport sse --scope user movebank-mirror-mcp http://127.0.0.1:8090/sse
```

When to use which: **stdio** for the typical single-user setup (one
researcher, one Claude Code session); **HTTP/SSE** when several clients
should share one warm server, when you change the server code often, or
when a daemon fits your deployment (e.g. a systemd unit or a container).

In either mode, the tools appear in Claude's tool list as
`mcp__movebank-mirror-mcp__list_studies`, etc.

### Other clients: pi with a local model

The server also works with [pi](https://github.com/earendil-works/pi), a coding agent that can
run against a local model (e.g. llama.cpp or vLLM). pi speaks MCP over
stdio and streamable HTTP, but not over the legacy SSE transport. So let
pi start the server with `--stdio`.

Add it to `~/.pi/agent/mcp.json` (or `.pi/mcp.json` in a project):

```json
{
  "mcpServers": {
    "movebank-mirror-mcp": {
      "command": "/absolute/path/to/movebank-mirror-mcp/build/install/movebank-mirror-mcp/bin/movebank-mirror-mcp",
      "args": ["--stdio"],
      "env": { "MOVEBANK_MIRROR_DIR": "/var/lib/mvb" },
      "exposure": "direct",
      "timeout": 600
    }
  }
}
```

`pi mcp add` writes the same entry except for `timeout`, which you then add
by hand:

```bash
pi mcp add movebank-mirror-mcp --exposure direct --env MOVEBANK_MIRROR_DIR=/var/lib/mvb -- /absolute/path/to/movebank-mirror-mcp/build/install/movebank-mirror-mcp/bin/movebank-mirror-mcp --stdio
```

Check the connection, then ask questions interactively or in one shot:

```bash
pi mcp list    # movebank-mirror-mcp: connected, 12 tools (direct, global)
pi
pi -p --tools 'mcp__movebank_mirror_mcp__*' "How many studies are in my Movebank mirror?"
pi -p "Draw a map of where the white storks (Ciconia) in my mirror died, and say how many deaths have no recorded site."
```

pi names the tools `mcp__movebank_mirror_mcp__<tool>`: every character
other than letters, digits and `_` becomes `_`. `--tools` with that pattern
leaves the model only this server's tools, which is handy for comparing
models.

Settings that matter:

- `exposure: direct` declares all 12 tools to the model, as Claude Code
  does. pi's default, `codemode`, makes the model write a script that finds
  and calls the tools.
- `timeout`: pi's default is 60 s per request; event queries on large
  studies can take longer.
- Text results over 20 KB reach the model with their middle cut out. The
  server's size budget (16 KB, `MOVEBANK_MIRROR_MCP_PAGE_KB`) keeps list
  results under that; results of other tools are small.
- `render_map` returns an image. pi passes it to the model only when the
  model's entry in `~/.pi/agent/models.json` has
  `"input": ["text", "image"]` (the default is text only). Otherwise the
  model can't see the map, only the text summary with the counts and the
  PNG's path.

---

## Pairs with the rest of the family

- [`movebank-api-client`](https://github.com/mcb77/movebank-api-client): Java client for the Movebank REST API
- [`movebank-mirror`](https://github.com/mcb77/movebank-mirror): sync studies to a local file/folder structure; its reader is this server's data access
- [`movebank-mirror-api`](https://github.com/mcb77/movebank-mirror-api): the same mirror as a Movebank-compatible REST API, for R and other clients
- [`movebank-rocker`](https://github.com/mcb77/movebank-rocker): pinned R environment for parallel R-based workflows

---

## License

LGPL-2.1, matching the rest of the family. See [LICENSE](LICENSE).

This is a community tool, not an official Movebank product. Built
independently against the public Movebank API surface.
