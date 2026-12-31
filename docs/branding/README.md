# Autark-OS brand kit

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./logos/logo-on-dark.svg">
  <img src="./logos/logo-on-light.svg" alt="Autark-OS" width="340">
</picture>

**Your apps. Your hardware.**

The two lit server bays in the Autark Labs house become the Autark-OS symbol.
The cyan case identifies the product. The two amber lights connect it to the
porch light in the company mark.

Use **Autark-OS** with a hyphen. Write **Autark-OS Community Edition (CE)**
on first mention when the edition matters. Use **Autark Labs** for the company.
“Bring it home.” is the company line. “Welcome home.” is the greeting in the
sign-in concept.

## Artwork

Use the C1 “Twin bays” logo when introducing the product. The [favicon](logos/favicon.svg)
puts the bays on a black rounded square. Use the transparent symbol in a
collapsed sidebar or mobile header. Keep the supplied proportions
and space around the mark. The SVGs include outlined lettering.

| Surface | Full logo | Symbol |
| --- | --- | --- |
| Midnight | [Color on dark](logos/logo-on-dark.svg) | [Color on dark](logos/symbol-on-dark.svg) |
| Light | [Color on light](logos/logo-on-light.svg) | [Color on light](logos/symbol-on-light.svg) |
| One ink on light | [Black](logos/logo-black.svg) | [Black](logos/symbol-black.svg) |
| One ink on dark | [White](logos/logo-white.svg) | [White](logos/symbol-white.svg) |

The D3 [Autark Labs logo](logos/labs.svg) and [house symbol](logos/labs-symbol.svg)
provide the starting artwork for the transitions. The [trademark policy](../../TRADEMARKS.md)
covers both identities.

## Color and type

| Role | On Midnight `#07152A` | On a light surface |
| --- | --- | --- |
| Server bays | Glacier `#55D8EE` | `#067890` |
| Status lights | Porchlight `#FFB827` | `#A44E08` |
| Product name | Snow `#F2F7FF` | Midnight `#07152A` |

The company wordmark uses Cream `#FFEBC6` on Midnight.
Use [Outfit](fonts/outfit-latin-wght-normal.woff2) at weight 755 for brand
headlines and [Manrope](fonts/manrope-latin-wght-normal.woff2) at 530 for body
copy. The wordmark was drawn from Outfit 710. Use the supplied artwork to
preserve its spacing. The Latin variable fonts ship with their
[Outfit](fonts/outfit-LICENSE.txt) and [Manrope](fonts/manrope-LICENSE.txt) licenses.

## Motion

| Film | Intended use | Full transition | Symbol only |
| --- | --- | --- | --- |
| [Door to bays](motion/door-to-bays.mp4) | First sign-in | 3.69 s | 2.71 s |
| [Into the bays](motion/into-the-bays.mp4) | Product introduction | 2.41 s | 1.43 s |

**Door to bays** opens the door over 450 ms. Half a second later the upper
light flashes, followed by the lower light 250 ms later. The camera moves into
the bays, the case turns cyan and the Autark-OS name fades in.
**Into the bays** begins with the house already lit and goes straight to the zoom.

Both silent MP4s are 1600 × 900 at 60 fps. They hold the opening and closing
frames for viewing. The durations above describe the animation itself.

The top-left logo plays **Door to bays** on the first visit in each browser
profile at each server address. You can type, open Settings or change pages
during playback. Select the logo to replay it. The collapsed sidebar and
mobile header use the symbol-only transition.

Reduced motion disables automatic playback. If browser storage is unavailable,
the intro stays off until you request a replay. The shorter **Into the bays**
is available for product introductions.

### Reuse the vector motion

[frames.mjs](motion/frames.mjs) draws either transition without a framework.
Pass the two trusted, unmodified SVG file contents as strings. Render the
returned SVG fragment inside a `viewBox="0 0 960 540"` on Midnight.

```js
import { makeRenderer, doorToBays, intoTheBays, duration } from "./motion/frames.mjs";

const render = makeRenderer(labsSvg, logoOnDarkSvg);
const firstFrame = render(doorToBays, 0);
const finalFrame = render(doorToBays, duration(doorToBays));
const symbolOnly = render(intoTheBays, 800, false);
```

For a fixed logo slot, pass `{ inline: true }` as the third argument to
`makeRenderer` and use a `0 0 509 96` viewBox, or `0 0 96 96` for the symbol.

The second argument to `render` is elapsed time in milliseconds. Pass `false` to both
`render` and `duration` for the symbol alone. The full version includes
480 ms for the Labs name to leave and 500 ms for the product name to appear.
