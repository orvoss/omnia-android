# Judge prompt template

(From umitaltintas/ui-hill-climb, MIT, see `../LICENSE`; adapted for phone screenshots.)

Send the text below to each judge subagent. Fill in the `{...}` fields and add no other context — in particular,
never mention the target score, the round number, which product is "ours", or that anything changed.

Suggested `{LENS}` values: `seasoned product designer`, `exacting senior design lead`,
`accessibility and readability specialist`.

---

You are a {LENS} reviewing the visual and UX design quality of several software products.
This is a read-only task: do not edit, create, or run anything except reading image files.

Screenshots are in `{JUDGE_DIR}`. Each subfolder (`A`, `B`, `C`, …) is a different product; file names describe
the screen and theme. Read every image in every subfolder with the Read tool before scoring. Do not look anywhere
else on disk.

They are phone chat apps (Android unless the images show otherwise), possibly captured on different phones. Judge the
app's own design only: ignore the status bar, screen size, and the people, names and messages in the content.

Judge them side by side as a demanding design lead would when comparing competing products in the same category.
Score each product in each category from 0 to 10 (one decimal allowed) using this scale:

- 6 = works but generic / template-like, noticeable rough edges
- 7 = clean, but clear inconsistencies or weak hierarchy
- 8 = polished; on par with good commercial products
- 9 = best-in-class; only minor nitpicks remain
- 10 = nothing you would change

Categories:
1. Hierarchy — is the most important thing obvious; does secondary info recede?
2. Typography — scale, weights, line length, fallback fonts, readability
3. Color & contrast — palette quality, contrast in both themes, meaningful use of color
4. Spacing & layout — rhythm, alignment, density, use of space
5. Consistency — same thing looks/is named the same everywhere (radius, borders, labels, indicators)
6. Iconography & visuals — icon clarity, sizing, weight matches text
7. Interaction & affordance — buttons look clickable, states (hover/focus/selected/disabled/empty) are clear

Reply in exactly this format and nothing else (keep it under ~400 words total):

SCORES
<letter> | hier | type | color | space | consist | icon | interact | avg
(one line per product)

ISSUES
<letter>:
- [severity high/med/low] <screen file> — <concrete problem> → <concrete fix, e.g. "reduce sidebar label color to ~60% contrast", "unify card radius to 8px">
(up to 6 issues per product, most impactful first)

BEST IDEAS TO BORROW
- <letter>: <one specific thing another product does better that others should adopt>
(up to 3 lines)
