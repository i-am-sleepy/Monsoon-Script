# Lite version: where the size goes (E5, claude-e, 2026-12-15)

Measured from the release APK of CI #156 (29,982,448 bytes). 1 MB = 1,048,576 bytes (what GitHub shows). "In APK" = bytes the file takes inside
the APK. Asset and library sizes are exact; code per feature is attributed from the R8 mapping and dex (approximate, shared strings spread
proportionally); version totals are estimates until such a build exists.

## APK by part (28.6 MB)
| Part | MB |
|---|---|
| Prediction packs: bn 5.68, en 3.37, rom 1.61 + bridge 0.06 | 10.73 |
| Emoji font (NotoColorEmoji.ttf) | 10.23 |
| Password manager: BouncyCastle resource files 1.18, code incl. libraries 1.24, resources.arsc share ~0.75, natives 0.11, Joda 0.11, wasm/passkey 0.06, rest ~0.25 | ~3.7 |
| Offline voice engine (libmonsoonvoice.so) | 2.78 |
| Avro assets (suggestion dictionary; autodict 17 KB) | 0.57 |
| Everything else (own code ~0.25, emoji list 0.08, icons/resources, manifest, zip) | ~0.6 |

## Code of the other features (KB in APK; wiring inside MonsoonIme/KeyboardView not included)
clipboard 54, themes 19, settings screens 18, voice 17, Avro 15, keyboard modes 10, calculator 10, emoji panel 8, prediction 7, translate 5,
edit panel 3. All together ~0.17 MB: removing them saves almost nothing.

## Removable without losing a feature (full app too; needs a build + test)
- `org/bouncycastle/pqc/**` LowMC tables (Picnic post-quantum signatures, unused by KeePass): 1.18 MB (`packaging.resources.excludes`).
- Library translations in resources.arsc (73 non-English languages; the app's strings are English): ~0.63 MB (`resourceConfigurations`).
- Option with a trade-off: compressed native libs (`useLegacyPackaging`): APK -1.5 MB, installed size bigger.

## Data options
| Prediction packs | MB |
|---|---|
| today (150k words + pairs + triples) | 10.7 |
| 30k words + 30k pairs per language (en 0.54, bn 0.92, rom 0.33) | 1.8 |
| 10k words only per language | 0.44 |
| none | 0 |
Sizes come from trimming the current packs by frequency; suggestion quality of small packs is NOT tested.
Emoji font -> the phone's own emoji font: -10.2 MB (the panel already hides what the phone cannot draw, so newer emoji disappear on old Android).

## Versions
| Version | APK |
|---|---|
| Full today | 28.6 MB |
| Full, free cleanup only | ~26.8 MB |
| Lite "smart": no passwords, no offline voice, system emoji, 30k packs | ~3 MB |
| Same without prediction packs (Avro spelling suggestions stay) | ~1.2 MB |
| Bare: English + Bangla typing and settings only | ~0.3 MB (rough) |

All androidx, Play-services and kotlin-reflect code in the APK comes from the password manager's dependencies (the app declares no others).
Effort: packs, font and voice lib are easy to leave out; removing the password manager (and other features) needs refactoring because the
keyboard code is wired to them. Suggested: a second build flavor `lite`, so the full app stays as it is.
