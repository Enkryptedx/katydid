# Bundled fonts

Both families are bundled in the APK (`app/src/main/res/font/`) rather than
fetched at runtime. A downloadable font arrives after the first frame, so the
app would render its own wordmark in a system fallback for a moment on every
cold start — on a screen whose whole job is to look trustworthy, that reads as
broken.

| Family | Weights bundled | Used for |
| --- | --- | --- |
| Space Grotesk | 500, 600, 700 | Headings, labels, numbers, the `katydid` wordmark, proximity words |
| Inter | 400, 500, 600, 700 | Body text and device names |

Static per-weight instances were taken from the Google Fonts CDN
(`fonts.gstatic.com`), not the variable `[wght]` files: a variable font needs
`FontVariation` settings on every call site, and the static cut is what Compose
matches against `FontWeight` without any of that.

## Licence

Both are under the SIL Open Font License 1.1, which permits bundling and
redistribution inside an application. Full texts:

- `OFL-SpaceGrotesk.txt` — Copyright 2020 The Space Grotesk Project Authors
- `OFL-Inter.txt` — Copyright 2020 The Inter Project Authors

The OFL is not a GPL-family licence and does not affect the Apache-2.0
licensing of the rest of this tree. Fonts bundled in an application are not a
"Modified Version" of the font software, so no renaming obligation is
triggered.
