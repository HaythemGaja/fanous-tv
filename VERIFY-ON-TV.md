# Verify on TV — Fanous TV 1.3-iptv.132 (vc142), ~15 minutes

Run in order. You need: an IPTV source already refreshed, one series with
episode names, one title with only a poster (no backdrop), and one title with
duplicate sources if you have one. Do the pattern-removal step (§1e) last in
its section — it clears every lock. Exact quoted words below are what the
code shows; if yours differ, that is the failure.

## 1. Pattern lock — set, confirm, unlock, change, remove (~3 min)

Entry facts (all steps): dots only, one per arrow press. Arrows append,
Back deletes the last arrow, Back again on empty cancels. New patterns are
4–8 arrows. There is no lockout and no attempt limit.

- **Set.** Do: lock anything for the first time — Settings → Family and
  reminders → Parental controls → lock a feature, or long-OK any title →
  Lock. With no pattern stored, that first lock asks you to choose one.
  Enter 4+ arrows, press OK.
  Correct: new dialog titled “Confirm your pattern” whose body reads
  “Confirm your pattern: enter the same arrows again.” Re-enter the same
  arrows, OK, toast “Locked.” Back in Settings the row reads “Pattern set”.
  Wrong: OK with fewer than 4 arrows does not close — toast “Keep going —
  at least 4 arrows.” and your dots stay. A 9th arrow does nothing.
- **Mismatch.** Do: repeat, but confirm with different arrows.
  Correct: toast “The patterns differed. Start again: choose a pattern,
  then confirm it.” and a fresh “Choose a pattern” dialog opens.
  Wrong: it silently stores the first entry, or accepts the mismatch.
- **Unlock + auto-submit.** Do: open Settings (asks “Enter your pattern”).
  Type exactly the stored number of arrows and stop — do not press OK.
  Correct: at the last arrow the dialog submits itself: correct pattern
  opens Settings. (Patterns from before this feature stored no length:
  OK-submit instead — also correct if yours is old.)
  Wrong: it waits forever after the full correct pattern, or submits early.
- **Wrong pattern.** Do: type a full wrong pattern the same length.
  Correct: toast “Incorrect pattern.”, dots clear, dialog stays open.
  Retry immediately — second and third wrong tries behave identically,
  no wait, no lockout. One correct entry then opens.
  Wrong: dialog closes, a timer/lockout appears, or a wrong pattern opens.
- **Playback gate.** Do: lock one title (long-OK it → Lock), try to play it.
  Correct: pattern prompt first; nothing plays on a wrong pattern; correct
  pattern plays the title. Leave Fanous for another app and return: the
  title prompts again (grants live in RAM only, for this foreground visit).
  Wrong: title plays patternless, or stays locked after the correct pattern.
- **Change.** Do: Settings → Change lock pattern, verify the current one,
  choose + confirm a new one. Cancel the verify once and check nothing changed.
  Correct: old pattern now fails (“Incorrect pattern.”), new one unlocks.
  Wrong: cancel still changes the pattern, or old pattern still works after a change.
- **Remove (do last).** Do: Settings → Remove lock pattern, verify, then Cancel
  at the confirmation; repeat and choose Remove pattern.
  Correct: confirmation reads “Remove lock pattern and unlock everything?” /
  “Your pattern and every lock will be cleared. This cannot be undone.”
  Cancel changes nothing. Remove clears the pattern and every lock: the
  locked title plays with no prompt, and both pattern rows vanish from
  Settings (no pattern set shows neither row — correct, not missing).
  Wrong: removal happens without verify+confirm, or locks survive removal.

## 2. Guest mode holes (~1.5 min)

- **Turn on/off.** Do: Settings → Family and reminders → Guest mode, flip the
  switch. Title reads “Guest mode · on/off”.
  Correct: both directions ask for the pattern first (creating one first if
  none is set); cancelling reopens the dialog showing the true state.
  Wrong: switch flips with no pattern ask, or shows the new state after cancel.
- **Only approved titles.** Do: with Guest on, check Home, Search (type an
  unapproved title), Continue/History, and Live TV categories.
  Correct: only approved categories/titles/channels appear anywhere; Home
  shows the Guest watch list first when it has entries. An unapproved title
  found any leftover way refuses to play: “Not available in Guest mode.”
  Wrong: an unapproved title plays from search, resume, history, guide, the
  mini-player, or a channel surf (zap / number / Last in §3).
- **Sensitive surfaces.** Do: in Guest mode open Settings, Control Center,
  Android settings/stock home, Apps, Inputs, and the account/source manager.
  Correct: every one asks for the pattern again, even right after a correct
  entry moments ago; cancel opens nothing.
  Wrong: any of them opens on a cached grant, or with no pattern at all.
  (One intended seam: with Guest on but the pattern just removed in §1e,
  these ask you to create a pattern first — fail-closed, correct.)
- **Read-only editing.** Do: Guest page → “Approved categories…” tick one;
  open the Guest watch list and pick an entry.
  Correct: title gains “· read-only”, message “Read-only in Guest mode.”,
  nothing saves. Approvals and the watch list change only with Guest off.
  Wrong: a tick applies in Guest mode and a new title/channels appears.

## 3. Live TV (~2.5 min)

- **Highlight does not play.** Do: open Live TV, move Up/Down through channels.
  Correct: the pane shows nothing new (or keeps the channel already
  previewing) and its hint reads “OK to preview · OK again to enlarge”.
  Highlighting alone never starts a stream and never adds to History.
  Wrong: picture/sound changes on highlight.
- **OK previews, browsing keeps it.** Do: OK a channel; then browse other
  categories, search and clear it, reload the list.
  Correct: first OK starts the channel in the pane (spinner, then picture).
  Browsing never stops it; under the pane, a different highlighted channel
  reads “Playing · <name> · OK to switch”. It stops only for a new preview,
  the screen going quiet, an account change, or access no longer permitting it.
  Wrong: preview stops when you change category or search.
- **Second OK enlarges.** Do: OK the channel already previewing; also Right
  into the pane with nothing playing and press OK there.
  Correct: second OK enlarges the same stream in place, full screen (no
  restart spinner). Hints: “OK to enlarge · Hold OK for options” on the
  channel, “OK to enlarge · ◀ to channels” on the pane. With nothing playing,
  pane OK previews the highlighted channel instead of a dead enlarge.
  Wrong: second OK restarts the channel, or pane OK does nothing.
- **Enlarged keys.** Do: on the enlarged picture press OK, Back, Back; then
  OK again and open the overlay's Options pill.
  Correct: OK raises the pill overlay; Back hides the overlay first, second
  Back shrinks to the pane with lists back. Options offers Full-screen
  player + Sleep timer (your explicit choice only — no key opens the
  separate player by itself). In the channel list, long-OK (“Hold OK for
  options”) opens that channel's menu instead: pin, move, details.
  Wrong: one Back exits everything, or OK reloads the channel.
- **Zap.** Do: full-screen player — Channel Up/Down, and Up/Down arrows with
  the transport away; zap past the last channel in its group.
  Correct: moves one channel in the group as listed, wrapping last → first
  (and first → last going back). Pane zap is OK on another channel;
  enlarged Prev/Next pills zap in place.
  Wrong: zap leaves the group, sticks at the end, or changes episode/title.
- **Last.** Do: in the full player play A, then B; press Last (key or pill), then again.
  Correct: first press returns to A, second returns to B (they swap). Before
  any second channel has played, Last does nothing and its pill is dimmed.
  Wrong: Last goes to a fixed “previous opened” channel, or works on channel one.
- **Number entry (full-screen player only — digits do nothing on the Live TV
  list screen).** Do: type `12`, then OK; type `7` and wait; type a huge
  number past the end.
  Correct: on-screen “12  <channel name>” while typing (number = 1-based place
  in All channels as listed on the Live TV screen). OK tunes now; no OK
  auto-tunes after 2 s idle. Back cancels. Leading `0` is ignored, max 4
  digits. Past-the-end shows “<n>  No such channel” briefly, channel unchanged.
  Wrong: tunes the wrong channel, needs OK always, or crashes on 9999.

## 4. Pause-live relay and scrub (~1.5 min)

- **Settings.** Do: Settings → Playback → Pause live TV.
  Correct: title “Pause live TV · buffering on · 256 MB” (your size), hint
  “Off applies now · on and size from next channel”, sizes 64–1024 MB.
  Turning off toasts “Live buffering turned off.” and the playing channel
  reloads direct at once; turning on/size apply from the next channel.
  Wrong: off waits for the next channel, or the title/hint hides the rows.
- **Status wording.** Do: play live full-screen, press OK for the transport.
  Correct (relay): “Live · buffering on this TV”, or “Behind live by m:ss ·
  buffering on this TV”; paused adds “Paused · …”. Correct (direct/failed):
  “Pause live TV buffering is not available for this stream.” (or “…for this
  channel.”) and the playing line/bar is absent — no fake bar.
  Wrong: a seek bar with no window, or pause silently allowed direct.
- **Pause + resume.** Do: on a relayed channel pause 15 s, resume.
  Correct: picture holds while the TV keeps buffering; resume continues
  behind live and the behind-by time kept growing. On a direct channel,
  Pause is refused (transport comes up, stream keeps playing).
  Wrong: resume jumps to the live edge after a relay pause (moment lost),
  or direct pause freezes then resumes at live with no warning.
- **Scrub.** Do: Left/Right (10 s; hold for 30 s steps) on the bare picture
  and on the playing line; scrub fully right.
  Correct: moves only inside the buffered window, clamped at both ends;
  line reads “LIVE” at the edge, “-mm:ss behind live” behind, span
  “mm:ss buffered” at right. Scrubbing to the right end returns to live —
  there is intentionally no Jump-to-live button. Staying paused past the
  window resumes from the oldest buffered moment (behind = full span).
  Wrong: scrub crosses into another channel, runs past live, or seeks direct play.

## 5. Stall / failover wording (~1 min, only as far as your sources allow)

- **Announcements.** Do: play a movie/episode/channel that has duplicate
  sources, one of them dead if you know one.
  Correct: “Trying source 1 of N · <name>”, then on failure
  “Source 1 didn't work (<cause>) — trying source 2 of N…” Causes name the
  failure plainly, e.g. “the provider refused this stream (HTTP 403)”,
  “the stream stopped responding” (a stall: played, then froze 30 s).
  Failover tries only the same episode/movie/channel, never advances the
  title, never happens silently, and only one stream plays at a time.
  Wrong: silent source switch, a different episode, raw exception text.
- **Relay failure.** Do: on a buffering channel, if the relay dies the line is
  “Live buffering stopped — trying this channel direct…” then direct play
  (or the failover announcement). Live playback never depends on the relay.
  Wrong: spinner forever, or the channel is abandoned without trying direct.
- **All sources fail.** Do: play a known-dead source (preview pane and
  mini-player too, if handy).
  Correct: full player dialog “Could not play this stream” + one sentence
  (“The provider refused this stream (HTTP 403).” / “The stream stopped
  responding.”); preview pane shows that sentence in the pane; mini-player
  toasts it and closes. A frozen last frame with no message is wrong.
  Wrong: bare “Couldn't play”, endless spinner, or a guessed cause.

## 6. Arabic search (~0.5 min)

Do: search twice for the same Arabic title, swapping spellings — ة↔ه
(e.g. type مدرسه for مدرسة), ى↔ي, إ/أ/آ for ا, stretched مدرسة with ـ,
and digits ١٩٨٤ for 1984. Try the same via voice if available.
Correct: every spelling finds the title, on keyboard search and in matching.
Wrong: only the exact spelling finds it (that is the old drift bug).

## 7. Episode cards — no duplicate S/E tag (~0.5 min)

Do: open a series whose provider episode names carry tags (“S01E01.Pilot”,
“s01e01 Pilot”, “S1 E6: Pilot” if present). Check the title-page episode
card, the Continue hero, and in-player opening card/transport.
Correct: one tag only — card “S1 E1 · Pilot” style; transport detail is the
bare episode title (tag stripped) with “Season n · Episode m” words in
metadata. Generic provider names (“Episode 6”) give way to the real title.
Wrong: “S1 E1 · s01e01 Pilot”, “S1 E1 · S1 E1 · Pilot”, or any doubled tag.

## 8. Hero art different from poster (~0.5 min)

Do: Home hero + a title page: (a) a title with a real backdrop, (b) a
poster-only title. Compare hero background with its poster card.
Correct: (a) hero shows the wide backdrop, card shows the poster — different
pictures. (b) background is a blurred, darkened wash of the poster, card
stays sharp — never the sharp poster stretched behind itself, never a
poster cropped into a wide band on the title page. Live titles show the
programme still, unchanged.
Wrong: sharp poster full-bleed behind its own card (even at w780), or a
sliced poster band.

## 9. Reminders (~1 min)

Do: on an upcoming / not-in-library title choose “Remind me” (title page
button or info dialog); then Settings → Family and reminders → Reminders.
Refresh data and reopen the app once.
Correct: button becomes “Reminder set ✓” / “✓ Reminder set”; list row reads
“Waiting · <name>” (or Released/Available), Settings row counts match
(“1 waiting”…). Checks run only on Refresh/open — never in the background.
Removing (button again, or Remove reminder in the list) deletes it at once.
A due reminder announces once (Released at TV-local midnight of the date,
Available when it lands in the library) and never twice.
Wrong: duplicate reminder for the same film under two entries, a toast in
the background with no Refresh/open, or re-announcing after Refresh.

## 10. Sleep timer / screensaver (~1.5 min)

- **Timer.** Do: player Options → Sleep timer (or Control Center tile:
  Off → 15 → 30 → 60 → 90 → 120 → Off). In a film/episode the list adds
  “End of episode” (live has no such row). Arm 15, check, then set Off.
  Correct: transport header shows “Sleep in 14:xx…”, tile shows “N min left”
  (“End of episode” when armed that way). At 1 minute left: toast “The TV
  goes to sleep in 1 minute”. At expiry playback pauses first, then the TV
  sleeps (film resumes in place; buffered live resumes behind live).
  Wrong: two timers disagree, timer survives leaving the player, or TV
  sleeps with sound still playing. No home helper set up is the one honest
  exception: paused + toast “Turn on Fanous TV's home helper to use this”.
- **Pause screensaver.** Do: pause a film and leave it 30 s; press a key.
  Correct: other artwork rotates every 10 s over the paused picture; the
  first key only exits back to the paused player (it does not resume/seek).
  No artwork resolved → no screensaver, paused frame stays.
  Wrong: key both exits and resumes/seeks, or a black/gray panel appears.
- **TV screensaver.** Do: Settings → Screensaver → Screensaver, pick e.g.
  Film pictures / Clock, then “Try it now”.
  Correct: choice saves (needs the helper grant once; without debugging it
  opens TV screensaver settings instead) and Try it now shows it.
  Wrong: picker lists nothing of yours, or saves without the TV changing.

## 11. Backup / restore (~1.5 min)

- **Dry run first.** Do: note one setting (e.g. subtitle size), change it,
  close settings. Settings → Files and backup → Back up settings and lists.
  Correct: “Saved to …tv-town-backup.json. Keep it to yourself. Includes
  settings, watchlist, history, pins, order, favorites, resume points and
  reminders. No account passwords, TMDB token or lock pattern.” File lives
  in the drive's TV Town folder when a drive is plugged in, else
  Downloads/TV Town. Low-space failure says so plainly.
  Wrong: backup claims success with credentials/pattern inside, or dies silently.
- **Restore.** Do: Restore settings from a backup.
  Correct: “Restored N settings. Fanous TV restarts…” and the app restarts
  into the backed-up values (your changed setting reverts). Restore merges —
  settings absent from the file are left alone; a damaged newest file falls
  back to an older valid one. The pattern and Guest state are NOT in the
  backup: locks may return with no pattern, and the first lock gate then
  asks you to create one (fail-closed — correct). Re-add the account on a
  new TV; scoped lists land by account.
  Wrong: restore wipes unmentioned settings, plants a pattern/password, or
  “No backup found…” appears while tv-town-backup.json is on the drive.
  (With no file present, “No backup found. Plug in the drive with
  tv-town-backup.json, or back up first.” is correct.)

## 12. Settings reachability — nothing important below the fold (~0.5 min)

Do: Settings → walk all 8 rail categories with Up/Down; Right into each;
Down to its last row; Left back to the rail.
Correct: Home and appearance · Shortcuts on Home · Library · Playback ·
Family and reminders · Screensaver · System and access · Files and backup.
Every section's rows fit without scrolling (the fullest, Home and
appearance, is exactly 7 of 7). With a pattern set, Family shows Parental
controls, Change lock pattern, Remove lock pattern, Guest mode, Reminders
in that order — all visible at once. Row values reflect stored state
immediately (“Pattern set · N locks”, “On · Buffer 256 MB”, “1 waiting”).
Longer sheets elsewhere show an “N of M” counter at the foot.
Wrong: Change/Remove pattern hidden below a fold, a section unreachable by
D-pad, focus trapped in the top bar/rail, or a row value lying after a change.

---

Done means: every Correct above observed once. Anything else is a defect —
note the section number, the exact words on screen, and what you pressed.
