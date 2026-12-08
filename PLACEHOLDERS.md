# BasicParkour placeholders

Both expansions share one data service, so the values are identical. Pick the syntax that matches your plugin.

- **PlaceholderAPI**: `%basicparkour_<name>%`, arguments joined with `_` (course id, then rank).
- **MiniPlaceholders**: `<basicparkour_<name>:arg1:arg2>`.

`<course>` is a course id. For endless runs use the generator template id or its leaderboard id; either works.
`<rank>` is the 1-based position on the leaderboard and defaults to 1 when left out.

Database values are cached for about 10 seconds and refreshed in the background. The first lookup after a restart
shows `...`. A rank with no entry shows `None` (text) or `0` (numbers). A player with no record has position `-`.
Leaderboards are cached to depth 1000; a recorded player deeper than that has position `>1000`.

## Leaderboard

`field` is one of `player`, `display`, `uuid`, `time`, `time_raw` (ms), `blocks`, `score` (same as `blocks`).

| PlaceholderAPI | MiniPlaceholders | Value |
|---|---|---|
| `%basicparkour_top_<field>_<course>_<rank>%` | `<basicparkour_top_<field>:<course>:<rank>>` | Entry at that rank |
| `%basicparkour_record_<field>_<course>%` | `<basicparkour_top_<field>:<course>>` | Rank 1 (the record) |
| `%basicparkour_total_<course>%` | `<basicparkour_total:<course>>` | Players with a record |

Examples: `%basicparkour_top_player_spiral_1%`, `<basicparkour_top_time:spiral:3>`, `%basicparkour_top_blocks_endless_1%`.

`display` uses the `player-display.format` from config.yml. In MiniPlaceholders it inserts the full component, so
prefixes and player heads show; in PlaceholderAPI it is legacy colour text and heads are dropped.

## Player

Without a course, these use the course the player is currently running.

| PlaceholderAPI | MiniPlaceholders | Value |
|---|---|---|
| `%basicparkour_position_<course>%` / `%basicparkour_position%` | `<basicparkour_position:<course>>` / `<basicparkour_position>` | The player's rank |
| `%basicparkour_pb_<course>%` / `%basicparkour_pb%` | `<basicparkour_pb:<course>>` / `<basicparkour_pb>` | Personal best time |
| `%basicparkour_pb_raw_<course>%` | `<basicparkour_pb_raw:<course>>` | Personal best in ms |
| `%basicparkour_pb_blocks_<course>%` | `<basicparkour_pb_blocks:<course>>` | Personal best blocks (endless) |

## Current session

| Name | Value |
|---|---|
| `in_session` | `true` / `false` |
| `current_course` | Course id |
| `current_course_display` | Course display name |
| `current_time` / `current_time_raw` | Elapsed time, formatted / in ms |
| `current_checkpoint` / `current_checkpoint_total` | Checkpoint index / total |
| `current_blocks` / `current_score` | Blocks cleared (endless) |
| `current_progress` | Percent of checkpoints reached (0 for endless runs) |
| `current_pb`, `current_pb_raw`, `current_pb_blocks` | Personal best on the current course |
| `current_position` | Rank on the current course |

## Courses and server

| PlaceholderAPI | MiniPlaceholders | Value |
|---|---|---|
| `%basicparkour_course_count%` | `<basicparkour_course_count>` | Loaded courses |
| `%basicparkour_active_sessions%` | `<basicparkour_active_sessions>` | Players currently running anything |
| `%basicparkour_course_display_<course>%` | `<basicparkour_course_display:<course>>` | Display name |
| `%basicparkour_course_checkpoints_<course>%` | `<basicparkour_course_checkpoints:<course>>` | Checkpoint count |
| `%basicparkour_course_players_<course>%` | `<basicparkour_course_players:<course>>` | Players currently on the course |

MiniPlaceholders also has `<basicparkour_is_ghost_enabled>` and `<basicparkour_player_display:<uuid>>`
(used internally by leaderboard holograms).

## Using them in holograms

Hologram lines are passed through PlaceholderAPI, and FancyHolograms resolves MiniPlaceholders, so either syntax
works in a `custom` hologram or in the leaderboard `lines:` layout, for example a "record holder" board:

```yaml
lines:
  - "<gold>Record</gold>"
  - "<basicparkour_top_display:spiral:1> <aqua><basicparkour_top_time:spiral:1></aqua>"
```
