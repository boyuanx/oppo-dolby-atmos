# Studio Design Guidelines

Canonical UI specification for the Android companion app (`local.audio.atmos`).
All colors, type sizes, and shared switch styling are defined in [Studio.java](Studio.java).

## Design Principles

- **Warm dark studio console**: Matte dark surfaces with restrained copper accents and clear contrast, without decorative chrome.
- **No wasted rows**: Fold secondary status (such as auto headroom) inline into existing control rows rather than giving low-priority readouts a dedicated line.
- **Collapse empty space**: Hide action bars (such as preset `Update` / `Revert` / `Save`) when no actions apply.
- **Consistent hierarchy**: Use the shared `Studio.TYPE_*` scale and `Studio.*` color tokens instead of ad-hoc font sizes or hex literals.

## Color Tokens

Defined as constants in `Studio.java`.

### Surfaces & Structure

| Token | Hex | Usage |
| --- | --- | --- |
| `INK` | `#141414` | Root window background |
| `PANE` | `#1F1F1F` | Elevated cards, popups, dialogs, grouped settings panels, channel bar |
| `BORDER` | `#423A34` | `1 dp` stroke on elevated popup and dialog surfaces |
| `DIVIDER` | `#35312E` | `1 dp` hairline separators inside popups and editor sections |
| `SWITCH_TRACK_ON` | `#795638` | Checked switch track tint |
| `SWITCH_TRACK_OFF` | `#504B46` | Unchecked switch track tint |

### Ink & Accents

| Token | Hex | Usage |
| --- | --- | --- |
| `WHITE` | `#F4F2EE` | Primary text, headings, selected chip text, switch labels |
| `SECONDARY` | `#D6D2CD` | Unselected list titles and secondary toolbar labels |
| `MUTED` | `#B9B5B0` | Subtitles, captions, helper copy, inactive controls, unchecked switch thumb |
| `COPPER` | `#D39960` | Interactive accents, active Dolby labels, active toggles, checked switch thumb, key actions |
| `GAIN` | `#EFBD8B` | Primary numeric dB readout beside the EQ slider |
| `RED` | `#D0142B` | Active EQ selection underline, selected speaker label, primary slider marker |

### Disabled State

- Controls, chips, labels, and switches: `0.38f` alpha.
- Frequency response plot: `0.32f` alpha.

## Typography Scale

Defined as `sp` integer constants in `Studio.java`.

| Token | Size | Weight / Tracking | Usage |
| --- | --- | --- | --- |
| `TYPE_SCREEN` | `23 sp` | `sans-serif-medium`, `-0.035` | Screen titles (`Studio`, `Settings`) |
| `TYPE_TITLE` | `20 sp` | `sans-serif-medium`, `-0.02` | Dialog/sheet titles (`7.1.4 presets`, `Save preset`, `Delete preset?`), channel editor header |
| `TYPE_POPUP_TITLE` | `17 sp` | `sans-serif-medium`, `-0.01` | Anchored popup headers (`Dolby processing`); also `17 sp` regular in `GAIN` for primary dB readout (`+3.5 dB`) |
| `TYPE_ITEM` | `15 sp` | regular | List rows, switch labels, mode picker rows, preset rows, delete confirmation subjects, full-width Settings action rows |
| `TYPE_CONTROL` | `13 sp` | regular | Horizontal bar chips (presets, `Channel level`, `31 Hz gain`), dialog actions (`Import`, `Export all`, `Cancel`, `Save`, `Delete`), empty-state guidance |
| `TYPE_CAPTION` | `12 sp` | regular | Subtitles, status/helper copy, inline headroom readout, compact toolbar triggers (`Dolby · Off ▾`, `10 bands ▾`), inline preset actions (`Update`, `Revert`, `Save`), fader labels (`Surround`, `Bass`) |
| `TYPE_OVERLINE` | `11 sp` | regular, `+0.14` | Compact uppercase/numeric layout badges (`7.1.4`, `STEREO`) |

Icon glyphs (`⋮`, `←`, `×`, `✓`) use `16–23 sp` inside `36–44 dp` square touch targets.

## Component & Layout Standards

- **Screen container**: Center content at `480 dp` max width with `18 dp` horizontal gutters.
- **Elevated popup and dialog surface**: `PANE` fill, `15 dp` corner radius, `1 dp` `BORDER` stroke, `12 dp` elevation.
- **Anchored popups & sheets**: Use `14 dp` horizontal card padding with `6 dp` inner item inset (`20 dp` optical inset). Separate popup headings from toggle lists with a `1 dp` `DIVIDER` rule.
- **Compound switches**: Always style through `Studio.styleSwitch(...)` — `TYPE_ITEM` (`15 sp`) title, `TYPE_CAPTION` (`12 sp`) muted subtitle via `RelativeSizeSpan(TYPE_CAPTION / (float) TYPE_ITEM)`, `2 dp` extra line spacing, `56 dp` minimum height, `14 dp` switch padding, `COPPER`/`MUTED` thumb, and `SWITCH_TRACK_ON`/`SWITCH_TRACK_OFF` track.
- **Touch targets**: Minimum `44 dp` for primary controls and chips, `48–56 dp` for list and switch rows (`36 dp` only for compact inline preset actions and the `⋮` overflow trigger).
- **Dolby Live EQ** shows the read-only 20-band curve in the existing response plot while Intelligent EQ is selected. Span the plot from the first measured band (47 Hz) to the last (19,688 Hz) on a logarithmic axis. Show the unit only at 0 dB. Use a GAIN trace with a copper fill that fades from 33% opacity at either plot limit to 6% at 0 dB, independent of the curve’s peaks. Start at ±3 dB. Ease out over 180 ms for peaks and ease back in over 360 ms after two seconds of headroom. Keep zero centered and move intermediate dB lines with the curve, fading crowded labels. Identify the plot with the Dolby double-D and IEQ tab. Keep help in Settings under Learn more so the preset strip contains only EQ choices. On pause, keep the axis fixed and ease the curve to zero over 420 ms as the graph fades to 55% opacity. On resume, ease from the displayed curve to the incoming gains over 320 ms while restoring full brightness.
- **7.1.4 channel meters**: In `SpeakerMap`, pair a `3`-unit micro bar tucked under each speaker label pill (`-108 dBFS` native wire floor compensated for software volume to `-54..0 dBFS` display, `DIVIDER` track, `COPPER` fill warming to `GAIN` above `-8 dBFS`, `RED` peak tick at `-3 dBFS`+) with a soft radial `COPPER` cabinet glow behind active speakers. Smooth the peak bar and RMS glow with the same 65 ms exponential time constant as Live EQ. The tick shows the highest incoming peak immediately and holds for 450 ms. Leave muted channels flat/unlit.

## Motion, Accessibility & Copy

- **Motion**: `Studio.ease()` (`PathInterpolator(0.2f, 0f, 0f, 1f)`), `220–340 ms`, gated on `Studio.motionEnabled(context)` to respect both Android’s animation setting and Studio’s Low power switch.
  - EQ curve morph & synchronized slider: `280 ms`; band highlight glide: `180 ms`; lock-state fade: `240 ms`.
- **Accessibility**: Set `setAccessibilityHeading(true)` on screen, sheet, and popup headings. Use `ACCESSIBILITY_LIVE_REGION_POLITE` for dynamic status readouts. Give icon-only buttons concise `contentDescription` and `tooltipText`.
- **Copy**: Use `Studio` as the user-facing app name. Use sentence case everywhere except `TYPE_OVERLINE` badges. Separate inline metadata segments with `  ·  `.
