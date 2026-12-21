# Brand

The Caboose mark, lockups, avatar and social cards. `make site/brand` draws every file here that is not marked as a source, so do not edit those by hand. Text in the SVG files is outlined to paths, so they need no font. The website publishes only the two icons, the favicon and the share card.

| File | Size | Use it for |
|---|---|---|
| `mark.svg` | vector, 24 x 30 | The arch on its own, on any ground |
| `lockup-on-light.svg`, `.png` | vector, 1180 x 240 | The mark and the name on a light surface |
| `lockup-on-dark.svg`, `.png` | vector, 1180 x 240 | The same on a dark surface |
| `avatar.svg`, `.png` | vector, 512 x 512 | A square or round profile picture |
| `github-social.png` | 1280 x 640 | The social preview of the repository, uploaded in its GitHub settings |
| `../assets/img/share-card.png` | 1200 x 630 | The picture chat apps show for a link to the website |
| `favicon-32.png`, `apple-touch-icon.png` | 32 x 32, 180 x 180 | Icons of the website |
| `demo-chat-light.webp`, `demo-chat-dark.webp`, `demo-live-look.webp`, `demo-live-answer.webp` | 2x | Source. Pictures of the demo phones on the landing page, for the README. Take them again when a demo changes |
| `brand.py`, `card.html`, `icon.html`, `touch-icon.svg`, `../favicon.svg` | | Sources |

## Colours

| Name | Hex | Where |
|---|---|---|
| Signal red | `#E23A22` | The arch |
| Cream | `#FFFBF2` | The two bars on the arch |
| Coal | `#141412` | The dark ground, and the name on a light surface |
| Paper | `#F6F3EA` | The light ground, and the name on a dark surface |

## Fonts

Archivo for everything: width 68 and weight 900 in capitals for the name and headlines, width 100 for text. The files and their licence are in `../assets/fonts/`.

## Rules

- Keep a quarter of the mark's height free on every side.
- Smallest size: the mark at 16 px high, the lockup at 20 px high.
- Do not recolour the arch, set the name in another typeface or draw the mark again.
- A new share card gets a new file name, because chat apps keep the old picture by its address.
