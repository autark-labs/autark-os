// Autark Labs D3 to Autark-OS C1. Render inside a 960 × 540 SVG on Midnight.
// Use the supplied, trusted SVG files as inputs. See ../README.md for playback.
const gold = "#FFB827";
const ice = "#55D8EE";
export const night = "#07152A";
const clamp = (t) => Math.max(0, Math.min(1, t));
const mix = (a, b, t) => a + (b - a) * t;
function ease(t, a, b) {
  const p = clamp((t - a) / (b - a));
  return p * p * p * (10 + p * (6 * p - 15));
}
const beat = (t, a, b) => Math.sin(Math.PI * clamp((t - a) / (b - a))) ** 2;
const move = (x, y) => `translate(${x} ${y})`;
const group = (art, transform = "", alpha = 1) =>
  alpha <= 0 || !art
    ? ""
    : `<g transform="${transform}" opacity="${alpha}">${art}</g>`;
const path = (d, fill) => `<path fill="${fill}" d="${d}"/>`;
const circle = (x, y, r, fill) =>
  `<circle cx="${x}" cy="${y}" r="${r}" fill="${fill}"/>`;
const two = (fn) => fn(0) + fn(1);
function lamp(x, y, r, flash = 0) {
  return (
    circle(x, y, r, gold) +
    (flash > 0
      ? group(circle(x, y, r * 1.85, gold), "", flash * 0.15) +
        group(circle(x, y, r, "#FFF2BC"), "", flash)
      : "")
  );
}
function slot(x, y, w, h, r) {
  return path(
    `M${x + r} ${y}h${w - 2 * r}q${r} 0 ${r} ${r}v${h - 2 * r}q0 ${r} ${-r} ${r}h${2 * r - w}q${-r} 0 ${-r} ${-r}v${2 * r - h}q0 ${-r} ${r} ${-r}Z`,
    night,
  );
}
const house =
  "M4 41Q4 37 7 35L44 6Q48 3 52 6L89 35Q92 37 92 41V87Q92 90 89 90H61L76 73V42L51 42V71L8 90Q4 91 4 87Z";
const shell = path(house, gold);
const slots = two((i) => slot(11.5, 37 + 17 * i, 32, 12, 2.8));
const plate = [
  "M13 12H77L91 26V38Q91 44 85 44H11Q5 44 5 38V20Q5 12 13 12Z",
  "M11 52H85Q91 52 91 58V76Q91 84 83 84H19L5 70V58Q5 52 11 52Z",
];
const tray = (i, x, y, k, art, tilt = 0) =>
  group(
    art,
    `${move(x, y)} rotate(${tilt}) scale(${k}) ${move(-48, -28 - 40 * i)}`,
  );

// Map the 32-unit cutouts in the house onto the full 86-unit plates.
// The lamps stay attached to their trays the whole time.
function drive(i, reveal, flash, uid, edgeLight = 0) {
  const y = 28 + 40 * i;
  const id = uid + i;
  const edge = -10 + 117 * reveal;
  const wipe = `<defs><clipPath id="${id}"><path d="M-4 0H${edge + y * 0.42}l-42 100H-4Z"/></clipPath></defs>`;
  const bay = path(plate[i], ice) + circle(24, y, 10, night);
  const bg =
    slot(5, y - 16, 86, 32, 7.525) + group(path(plate[i], ice), "", edgeLight);
  return (
    (reveal < 1 ? group(bg, "", 1 - ease(reveal, 0.35, 1)) : "") +
    (reveal > 0 && reveal < 1
      ? wipe + `<g clip-path="url(#${id})">${bay}</g>`
      : reveal === 1
        ? bay
        : "") +
    lamp(mix(23.8125, 24, reveal), y, mix(8.734375, 5.4, reveal), flash)
  );
}
function zoom(t, uid, flashLights = true) {
  const p = ease(t, 160, 1250);
  const z = 1 + 1.6875 * p + 0.2 * beat(t, 725, 1280);
  const x = mix(48, 27.5, p),
    y = mix(48, 51.5, p);
  const camera = `translate(48 48) scale(${z}) ${move(-x, -y)}`;
  const casing = group(shell, camera, 1 - ease(t, 535, 1020));
  return (
    casing +
    two((i) => {
      const s = t - 85 * i;
      const lock = ease(t, 750, 1260);
      const cx = 48 + (27.5 - x) * z,
        cy = 48 + (43 + 17 * i - y) * z;
      return tray(
        i,
        cx,
        mix(cy, 28 + 40 * i, lock),
        z / 2.6875,
        drive(
          i,
          ease(s, 605, 1210),
          flashLights ? beat(s, 0, 310) + beat(s, 890, 1320) : 0,
          uid,
        ),
      );
    })
  );
}
// Use the original D3 opening and blink timing. Once the second lamp has
// settled, the undistorted house is the starting pose of Into the bays.
const doorOpen = 450;
const firstFlash = doorOpen + 500;
const secondFlash = firstFlash + 250;
const zoomStart = secondFlash + 240;

function startup(t, uid) {
  if (t >= zoomStart) return zoom(t - zoomStart + 160, uid, false);

  // The panel pivots around the right jamb. Its free edge recedes into the room.
  const angle = (ease(t, 40, doorOpen) * Math.PI) / 2;
  const depth = 1 / (1 + 0.26 * Math.sin(angle));
  const width = 25 * depth * Math.cos(angle);
  const x = 76 - width;
  const panel = group(
    `<path d="M${x} ${57 - 15 * depth}L76 42V73L${x} ${57 + 16 * depth}Z" fill="#E5971A" stroke="${night}" stroke-width="1.65" stroke-linejoin="round"/>
     <ellipse cx="${x + width * 0.2}" cy="57" rx="${width * 0.07}" ry="1.75" fill="${night}"/>`,
    "",
    1 - ease(t, doorOpen - 70, doorOpen),
  );

  const defs = `<defs>
    <linearGradient id="${uid}-beam" x1="0" y1="1" x2=".8" y2="0">
      <stop stop-color="${gold}"/><stop offset=".69" stop-color="#FFF3B8"/><stop offset="1" stop-color="${gold}"/>
    </linearGradient>
    <radialGradient id="${uid}-halo">
      <stop stop-color="#FFFACB"/><stop offset=".18" stop-color="#FFD05D" stop-opacity=".93"/>
      <stop offset=".4" stop-color="#FF9B0E" stop-opacity=".44"/><stop offset="1" stop-color="#FF8400" stop-opacity="0"/>
    </radialGradient>
    <clipPath id="${uid}-door"><path d="M50 41H77V73.5L62 90H7L50 70Z"/></clipPath>
  </defs>`;
  const edge = 71 + 20 * ease(t, 125, doorOpen);
  const glow = ease(t, 65, 385) * (1 - ease(t, 385, 830));
  const beam = `<g clip-path="url(#${uid}-door)">
    <rect y="${edge}" width="96" height="21" fill="${gold}"/>
    <rect width="96" height="${edge}" fill="url(#${uid}-beam)" opacity="${glow}"/>
  </g>`;
  const leds = two((i) => {
    const y = 43 + 17 * i;
    const elapsed = t - (i ? secondFlash : firstFlash);
    const on = ease(elapsed, 0, 75);
    const flash = on * (1 - ease(elapsed, 75, 200));
    return (
      group(lamp(18.5, y, 3.25), "", 0.15 + 0.85 * on) +
      group(
        circle(18.5, y, 15, `url(#${uid}-halo)`) +
          circle(18.5, y, 3.3, "#FFF8DE"),
        "",
        flash,
      )
    );
  });
  return defs + beam + shell + slots + panel + leds;
}

const lead = 480;
const tail = 500;

export const intoTheBays = { key: "zoom", ms: 1430, draw: zoom };
export const doorToBays = {
  key: "startup",
  ms: zoomStart + 1270,
  initial: startup(0, "startup"),
  draw: startup,
};

export const duration = (motion, full = true) => motion.ms + (full ? lead + tail : 0);

// The first group contains the symbol. The remaining paths outline the name.
function parts(svg) {
  const start = svg.indexOf("<g ");
  const end = svg.indexOf("</g>") + 4;
  const close = svg.indexOf("</svg>");
  if (start < 0 || end <= start || close <= end) {
    throw new Error("Use the full Labs and Autark-OS logos from the brand kit.");
  }
  return [svg.slice(start, end), svg.slice(end, close)];
}

export function makeRenderer(labs, os, { inline = false } = {}) {
  const [d3, labsType] = parts(labs);
  const [c1, osType] = parts(os);
  return (motion, time, full = true) => {
    const t = time - (full ? lead : 0);
    const arrive = full ? ease(t, -lead, 0) : 1;
    const leave = full ? ease(t, motion.ms, motion.ms + tail) : 0;
    const intro = 1 - arrive;
    const symbol =
      t <= 0
        ? (motion.initial ?? d3)
        : t >= motion.ms
          ? c1
          : motion.draw(t, motion.key);
    let type = "";
    if (intro > 0)
      type = group(
        labsType,
        move(-13 * arrive, 0),
        1 - ease(t, -lead, -lead + 260),
      );
    if (leave > 0)
      type = group(
        osType,
        move(-12 * (1 - leave), 0),
        ease(t, motion.ms + 205, motion.ms + tail),
      );
    if (inline) {
      // Keep the bays anchored in the logo slot as the longer Labs name fades.
      const fit = 509 / mix(509, 558, intro);
      return group(symbol + type, `${move(0, 48 * (1 - fit))} scale(${fit})`);
    }
    const scale = 2.45 - (intro + leave) * 1.23;
    const x =
      480 - (1.22 * (intro * (558 - 96) + leave * (509 - 96))) / 2;
    return group(
      symbol + type,
      `${move(x, 270)} scale(${scale}) translate(-48 -48)`,
    );
  };
}
