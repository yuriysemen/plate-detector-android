---
id: REQ-045
title: End-User App — Plate Number Pattern Resolution (UA + EU, Formats in Use Since 2010)
status: done
priority: high
depends_on: REQ-039
---

## Summary

Turn the raw OCR text of a detected plate into a **validated, properly formatted plate number**,
such as `AA 2345 BC`. To do that, match the text against a catalogue of known plate patterns for
Ukraine and EU countries. The catalogue covers every format issued, or still legally on the road,
since 2010.

Each character position in a pattern is a **letter slot** or a **digit slot**. OCR often confuses
look-alike characters, and these are repaired depending on the slot. A digit read in a letter slot
is turned into its look-alike letter (`8 → B`). A letter read in a digit slot is turned into its
look-alike digit (`B → 8`). These repairs are **pattern-specific**: a repair is allowed only when
the resulting character is legal in that pattern's alphabet. For example, `0 → O` is valid on a
Ukrainian plate but not on a Spanish one, where vowels are never issued.

## Motivation

Today `PlateOCR.cleanPlateText()` only uppercases the text and drops anything that isn't a letter
or digit. As a result:

- the number is shown unformatted (`AA2345BC`), sometimes with junk from the plate frame, the
  blue `UA`/EU country band or a dealer sticker;
- classic OCR confusions (`8/B`, `0/O/D`, `1/I`, `5/S`, `2/Z`) leave numbers that can never exist;
- there's no notion of which country the plate is from, or whether the reading is plausible at all.

## Scope

- **App:** `android-end-user-app` only. The collection app's copy of `PlateOCR` is out of scope;
  see the open questions.
- **Code:** a new pure-Kotlin component, `PlateNumberResolver`, with no Android dependencies so it
  can be fully unit-tested. `PlateOCR` calls it after OCR.

## Functional requirements

### FR-1 Pattern catalogue

1. Each pattern is declared as data, not as a hand-written regex. A pattern has:
   - `id`, for example `UA_STANDARD_2004`
   - `country`, an ISO 3166-1 alpha-2 code such as `UA`, `PL` or `DE`
   - `slots`, a sequence of `L` (letter), `D` (digit) or a fixed literal
   - `letterAlphabet`, the set of letters allowed in `L` slots for this pattern
   - `display`, the grouping and separators used when formatting, for example `LL DDDD LL` →
     `"AA 2345 BC"`, or for France `LL-DDD-LL` → `"AB-123-CD"`
   - optional `validators`, such as a region-code whitelist for the first group or forbidden
     combinations
   - `validFrom` and `validTo` (issued-since / withdrawn-at), so the "in use since 2010" rule is
     visible and testable
   - `priority`, used to break ties
2. Patterns that were issued **before** 2010 but **may still legally be on the road** are
   included. One example is Ukraine's 1995-era format if it's confirmed to still be valid.
   Formats withdrawn before 2010 are excluded.

### FR-2 Ukraine (phase 1, required)

| Pattern id | Format | Example | Notes |
|---|---|---|---|
| `UA_STANDARD_2004` | `LL DDDD LL` | `AA 2345 BC` | Standard civilian plate, in use throughout 2010+. First `LL` = region code, last `LL` = series. |
| `UA_STANDARD_2004_TWO_ROW` | `DDDD` / `LL LL` (two rows) | `2345 / AA BC` | Square and motorcycle plates. ML Kit returns two lines, so line order must be normalised before matching. |
| `UA_LEGACY_1995` | `DDDDD LL` / `DDD-DD LL` | `12345 KA` | **To verify:** include only if still legal on the road after 2010. |

- **UA letter alphabet:** only the 12 Cyrillic letters that have Latin look-alikes are issued:
  `A B C E H I K M O P T X`. OCR returns the Latin forms. Any Cyrillic code points that do appear
  are mapped to their Latin twins first (`А→A`, `В→B`, `С→C`, `Е→E`, `Н→H`, `І→I`, `К→K`, `М→M`,
  `О→O`, `Р→P`, `Т→T`, `Х→X`).
- **Region codes:** the first `LL` is checked against the official region-code list, including the
  second set of codes added in 2013 (`K*`, `H*`, `I*`). The list is kept as data in one file and
  **must be verified against the current official MVS/HSC table** before implementation. A reading
  whose region code isn't on the list may still be returned, but it's ranked below one that is.
- Individual (vanity) plates, diplomatic, military, police and transit plates are out of scope
  for phase 1; see the open questions.

### FR-3 EU countries (phase 2)

These are the current formats to include. Each row is checked against an authoritative source
when it's implemented. Rows marked "verify" are uncertain.

| Country | Pattern(s) since 2010 | Example | Alphabet notes |
|---|---|---|---|
| FR | `LL-DDD-LL` (SIV, since 2009) | `AB-123-CD` | No `I`, `O`, `U`; `SS` not allowed |
| IT | `LL DDD LL` | `AB 123 CD` | No `I`, `O`, `Q`, `U` |
| ES | `DDDD LLL` | `1234 BCD` | Consonants only, no `Q`, no `Ñ` |
| PT | `LL-DD-LL` (2020+); `DD-DD-LL`, `DD-LL-DD`, `LL-DD-DD` (older, still on road) | `AA-12-BB` | |
| DE | `L{1,3} L{1,2} D{1,4}` + optional `E`/`H` | `B AB 1234` | District code needs a whitelist; groups have variable length |
| PL | `LL DDDDD`, `LL DDDDL`, `LLL DDDDL`, … | `WA 12345` | Many variants; district-code whitelist |
| CZ | `DLD DDDD` | `1A2 3456` | |
| SK | `LL-DDDLL` (pre-2023), new 2023 format (verify) | `BA-123AB` | verify |
| HU | `LLL-DDD`; `LL LL-DDD` (2022+) | `ABC-123`, `AA BC-123` | |
| RO | `L DD(D) LLL`, `LL DD LLL` | `B 123 ABC`, `CJ 12 ABC` | County whitelist |
| BG | `L(L) DDDD LL` | `CA 1234 AB` | Same Cyrillic/Latin look-alike alphabet as UA |
| LT | `LLL DDD` | `ABC 123` | |
| LV | `LL-DDDD` | `AB-1234` | |
| EE | `DDD LLL` | `123 ABC` | |
| BE | `D-LLL-DDD` (since 2010), `LLL-DDD` (older, still on road) | `1-ABC-123` | |
| NL | side-codes 4–11 (for example `DD-LLL-D`, `D-LLL-DD`, `LL-DDD-L`, …) | `12-ABC-3` | No vowels; no `C`, `Q` |
| AT, others | listed later | | Open question: which countries are actually needed |

### FR-4 Text normalisation (before matching)

1. Uppercase the text, then map Cyrillic look-alikes to Latin (FR-2).
2. Split the OCR result into lines and tokens, keeping line and token boundaries as **hints**, not
   hard separators.
3. Remove **country-band noise**. Drop a leading `UA`, an EU country code (`D`, `PL`, `F`, `I`,
   `E`, …) or the circle of EU stars when it's read as a separate short token at the left edge.
   Record the dropped code as a **country hint**.
4. Remove separators (`-`, `·`, spaces, `:`).
5. For two-row plates, try both line orders.

### FR-5 Slot-aware character repair

The confusion table is shared:

| OCR char | In a digit slot → | OCR char | In a letter slot → |
|---|---|---|---|
| `O`, `D`, `Q` | `0` | `0` | `O` (or `D`, `Q` if the pattern allows) |
| `I`, `L`, `J` | `1` | `1` | `I` (or `L`, `J`) |
| `Z` | `2` | `2` | `Z` |
| `A` | `4` | `4` | `A` |
| `S` | `5` | `5` | `S` |
| `G` | `6` | `6` | `G` |
| `T` | `7` | `7` | `T` |
| `B` | `8` | `8` | `B` |

For each candidate pattern:

1. A character that already fits its slot (a digit in a `D` slot, or an allowed letter in an `L`
   slot) is kept at cost 0.
2. A character in the wrong class is repaired with the table, but **only if the result is legal for
   that pattern and slot**. In a letter slot, the repaired letter must be in `letterAlphabet` and
   satisfy any validator for that position. Each repair costs 1. Examples:
   - UA: `8 → B` ✓, `0 → O` ✓, `1 → I` ✓, `4 → A` ✓, `7 → T` ✓, `5 → S` ✗ (`S` isn't issued in
     UA), `2 → Z` ✗.
   - ES: `8 → B` ✓, `0 → O` ✗ (vowel) but `0 → D` ✓, `4 → A` ✗ (vowel).
   - IT: `1 → I` ✗, `0 → O` ✗.
3. A letter that's in the right class but not allowed by the alphabet, such as `S` in a UA letter
   slot, makes this pattern fail. The one exception is a letter-to-letter look-alike seen on
   device: `L` read for `I`, which costs 1 repair.
4. A pattern fails when the number of repairs is more than `maxRepairs = min(2, slotCount / 4)`.
   That's 2 repairs for 8 or more slots and 1 for shorter formats. Formats of 7 slots or fewer with
   no region whitelist get **no** repairs unless the OCR spacing matches their layout exactly.
5. Matching may skip extra characters around the plate (frame text, stickers), at most
   `MAX_SKIPPED` = 4 characters, and only for patterns with 7 or more slots. Skipped text must be
   **whole OCR tokens**. The exception is a single stray character glued to either end of the whole
   text (a frame edge read as `J`, `|` or `E`, as in `BX 3784HAJ`). It may be cut off at cost 1.2,
   which is more than a repair, so `8A 2345 BC` is still repaired to `BA 2345 BC` rather than read
   as `A 2345 BC`.
6. **OCR spacing is evidence.** The OCR's spaces, hyphens and line breaks are kept as token breaks.
   A window whose breaks equal the pattern's group breaks gets a bonus, and an extra bonus when the
   separator kinds match as well (`-` vs space). This separates formats that use the same
   characters, such as FR `AB-123-CD` and SK `AB-123CD`. An OCR break where the pattern has none
   rejects patterns without a region whitelist (`694-966` is not PT `LL-DD-DD`). Patterns with a
   whitelist pay +0.5 per break instead, since OCR sometimes splits a widely spaced group
   (`AA 0084 T K`). RO and BG set `strictRegion`, so an unknown region code rejects them (`AX08 JVA`,
   a UK plate, isn't Romanian). Patterns with no code whitelist and variable structure (DE, PL),
   and SK (whose coat of arms always leaves a gap) set `requireLayout`: they match only when the OCR breaks equal the
   pattern's groups exactly, so ordinary words like `HELLO` aren't read as German plates.

### FR-6 Ranking and result

1. Every successful pattern match becomes a candidate. Candidates are ranked by a **weighted
   score**, lowest first:

   | Term | Weight |
   |---|---|
   | each repair | +1.0 |
   | each skipped character | +0.3 |
   | region code on the whitelist / not on it | −1.0 / +0.5 |
   | country band hint matches the pattern's country | −1.5 |
   | OCR breaks equal the pattern's groups / separator kinds too | −0.3 / −0.1 |
   | country order (`COUNTRY_ORDER`: UA, PL, SK, HU, RO, BG, DE, CZ, LT, LV, EE, FR, IT, ES, PT, BE, NL) | +0.02 per place |
   | pattern `priority` | +0.005 per step |

   A weighted score is used instead of a strict order, so that a whitelisted region can't win by
   skipping a lot of junk.
2. The resolver returns a `PlateNumber`:
   `formatted` (for example `"AA 2345 BC"`), `normalized` (`"AA2345BC"`), `country`, `patternId`,
   `repairs` and `repairedPositions`, `skippedChars`, `regionKnown`, `rawText` and `confidence`.
3. If no pattern matches, it returns `null`. The raw text is kept on the detection for debugging
   only.

### FR-7 App integration

1. `PlateOCR.recognizePlate()` calls the resolver. `OCRResult` gains a `plate: PlateNumber?`
   field.
2. The overlay label shows `plate.formatted` when the number is resolved (since 2026-12-14 the
   box is also drawn green then, red otherwise — `plateBoxColor()`). If it isn't resolved,
   the label shows nothing extra. Showing the raw text in a muted style is an open question.
3. Resolution runs on the analysis thread, and its cost must be small next to the OCR call itself
   (target < 1 ms per plate).

## Implementation (2026-12-11)

Built in `android-end-user-app`. Unit-tested, verified on the SM-A266B, and confirmed working by the user on
2026-12-11.

- `plates/PlatePattern.kt`: the layout language (`L`, `D`, `[set]`, separators), group breaks,
  region lookup, formatting and canonical reordering for two-row plates.
- `plates/PlatePatterns.kt`: the catalogue. It holds UA (standard and two-row), FR, IT, ES, PT (4),
  CZ (2), SK (pre-2023), HU (2), RO (3), BG (2), LT, LV, EE, BE (2), NL side-codes 4–14,
  PL (16 variants) and DE (generated variants, with optional `E`/`H`). `ALL` is filtered to
  `inUseSince(2010)`.
- `plates/PlateNumberResolver.kt`: normalisation, band hint, line permutations, slot-aware repair
  within `maxRepairs = min(2, slots / 3)`, and scoring.
- `PlateOCR.recognizePlate()` sets `OCRResult.plate`, and debug builds log the resolution. The
  overlay label shows `plate.formatted` and nothing when the number is unresolved.
- `PlateNumberResolverTest`: 30 tests, including a speed check (< 5 ms per call on the JVM) and
  readings captured on the SM-A266B.

**On-device runs (SM-A266B, 2026-12-11)**, using plate photos and a synthetic UA plate grid shown on
a monitor:

- Run 1 found false positives: the UK `AX08 JVA` read as RO, and garbage such as `694-966` read as
  PT and NL. Fixed with `strictRegion`, the contradicting-break rule, and fewer repairs for short
  formats.
- Run 2 resolved most UA plates correctly, including the repairs `KAD891 AC` → `KA 0891 AC` and
  `AI S067 KB` → `AI 5067 KB`. It missed stray end characters (`BX 3784HAJ`), `L` for `I`
  (`KI 2172PL`) and a split series (`AA 0084 T K`), and it read plates missing a character as SK.
  All of these were fixed and added as tests.
- Neither run had a crash.

Defaults used for the open questions until they're answered: all EU rows from FR-3 that could be
written down with reasonable confidence; no UA special plates; no UA 1995-era format; unresolved
text isn't shown; fixed country order with UA first; collection app unchanged.

Known limitations:

- A plate missing one character can still fit another country's format. For example `H9503 KC`
  (really `BH 9503 KC`) reads as BG `H 9503 KC`. Multi-frame voting would fix this.

- A band code merged into the plate token (`UAAA2345BC`) isn't split, because only whole tokens are
  skipped.
- DE and PL depend on the OCR keeping the plate's spacing.
- Region and district whitelists marked VERIFY still need checking.

## Non-functional requirements

- The pattern catalogue and region-code lists live in one Kotlin data file, so adding a country
  doesn't change the resolver's logic.
- No network access is needed. The app has no INTERNET permission since v0.0.17.

## Verification

- **Unit tests** in `PlateNumberResolverTest`, at minimum:
  - UA: `AA2345BC` → `AA 2345 BC`; `AA234BBC` → `AA 2348 BC` (`B → 8` in a digit slot);
    `8A2345BC` → `BA 2345 BC` (`8 → B` in a letter slot); `0A...` → `OA...` only if `OA` is a
    valid region (otherwise ranked lower); `UA AA 2345 BC` → band stripped and country hint `UA`;
    `5A2345BC` → no UA match (`S` isn't issued).
  - Pattern-specific repair: `1234 8CD` → ES `1234 BCD`; `1234 0CD` isn't repaired to ES (vowel).
  - Too many repairs → `null`.
  - Two-row plate given in either line order.
  - An ambiguous string that matches two countries is ranked by the country hint and then by
    priority.
- **Golden set:** about 50 real OCR outputs from the end-user app's debug logs (`PlateOCR` already
  logs `Raw text`), each labelled with the true number. Report the share resolved exactly before
  and after this change.
- **On device:** check UA plates in daylight and at night. The formatted number appears in the
  overlay label.

## Out of scope

- Multi-frame voting or tracking. Combining readings of the same plate over several frames would
  be a natural follow-up REQ.
- Letter-to-letter or digit-to-digit confusions (`M/H`, `3/8`).
- Retraining or replacing ML Kit OCR.
- Any non-EU country other than UA (for example MD, GB, CH, NO). This can be added later through
  the catalogue.

## Open questions

1. **EU coverage:** should all EU countries be included, or a shortlist? The proposed shortlist is
   the UA neighbours plus common transit countries: PL, SK, HU, RO, BG, DE, CZ, LT.
2. **UA special plates:** should individual (vanity), transit, diplomatic, military and police
   formats be supported? Vanity plates can't really be validated.
3. **UA 1995-era plates:** are they still legal after 2010? If they are, include
   `UA_LEGACY_1995`.
4. **Unresolved text:** when no pattern matches, should the overlay show the raw OCR text
   (muted), or nothing?
5. **Country priority:** is a fixed order (UA first) enough, or should the user pick preferred
   countries in Settings?
6. **Collection app:** should the collection app get the same resolver, for example to pre-fill
   plate text in the dataset metadata? It's out of scope in this draft.
