# T13 — Settings reorganisation (provisional, unverified source)

Based on T12. The requested “default above” layout was not present in the
provided conversation or source; this is a provisional grouping, not a claim
that the specified reference order was implemented. Supply the reference to
finish 13a exactly.

The eight sections are Home and appearance; Shortcuts on Home; Library;
Playback; Family and reminders; Screensaver; System and access; Phone, files
and backup. Existing rows and IDs are retained. The first section is selected
on open, with the same GlassSheet UI and focus mechanics.

Playback defaults opens a child page for the existing global subtitle size and
background settings, using the same SubtitleStyles store as the player. The
player's per-title overrides still take precedence. These are the only playback
defaults exposed here; VLC applies styles at the next engine start. T10's
player implementation has not been verified. Subtitle changes in the player
are governed by its own existing access paths, not these settings-page locks.

Pause live TV, Kids mode and Reminders are explicit “Not available” actions:
activation explains the status and does not enable a feature or save a fake
setting. Guest Mode and live buffering remain unfinished WIP (see T8/T9
reports); no reminder implementation was found. “Kids mode” uses the requested
row label but refers to the incomplete Guest Mode. Parental controls remain
available separately. Do not use these rows as protection or timeshifting.

`SettingsCatalog.MORE` contains only actual destinations, plus section VALUE
pickers: for VALUEs GlassSheet uses a value capsule rather than drawing the
arrow, but `more` is still required for Right to open their picker instead of
calling `change`. Removed stale tags, and added missing metadata, receive,
control, parental controls and picker tags. The new unavailable actions have
no arrow. Existing phone connect is a pre-existing no-op, not a new feature.
`Customize.rememberSettings` enumerates selectable rows across every section,
excluding parental controls to keep the administrator recovery path reachable;
existing IDs remain stable and the four new root rows can be restricted. The
subtitle child rows inherit the root Playback defaults lock. The individual
settings list continues to reflect conditional rows at the time the page was
constructed.

Verification: a static script checked the eight sections, current more tags,
new handlers and brace balance. `SettingsCatalogTest` adds JUnit cases for
arrow/tag policy and remembering restrictions. **Java, Gradle and the Android
SDK are not installed here**, so compilation and JUnit tests were not run and
no APK is provided. Please test D-pad OK/Right/Back on each row, changing and
reopening subtitle defaults and their per-title overrides, locking each new
entry, parental-control recovery, category scrolling on TV, and restoration
from each child dialog. Prior T8–T12 limitations remain; this drop does not
complete or validate them.
