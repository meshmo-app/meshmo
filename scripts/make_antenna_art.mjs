#!/usr/bin/env node
// Draw the two pictures of the Antenna screen, a phone linked to a radio box and a small map,
// for light and dark mode. Writes the iOS imagesets and every Android density.
//
// Needs sharp, which the website already installs:
//   node scripts/make_antenna_art.mjs ../passmot-site/node_modules/sharp
import { createRequire } from "node:module";
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

if (!process.argv[2]) {
  console.error("usage: make_antenna_art.mjs <path to node_modules/sharp>");
  process.exit(1);
}
const sharp = createRequire(import.meta.url)(resolve(process.argv[2]));
const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");

const KIT = {
  light: { body: "#174B3C", screen: "#F6F3EC", mine: "#F3A46B", theirs: "#D7E4DA", link: "#174B3C", rod: "#102C23", base: "#B8B49F", glass: "#102C23", waves: "#9C4F1D" },
  dark: { body: "#2F7355", screen: "#1C1E1D", mine: "#F3A46B", theirs: "#8AC6A7", link: "#8AC6A7", rod: "#B8B49F", base: "#7F8582", glass: "#102C23", waves: "#F3A46B" },
};
const MAP = {
  light: { land: "#E6EBDD", hills: "#D5DFC8", river: "#B5CFC9", roads: "#FFFDF7", halo: "#9C4F1D", ring: "#FFFDF7" },
  dark: { land: "#2C3631", hills: "#35443B", river: "#3E5F5B", roads: "#4A544E", halo: "#F3A46B", ring: "#1C1E1D" },
};

function kit(c) {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="36 4 234 116">
<g transform="rotate(-6 70 72)"><rect x="46" y="28" width="48" height="86" rx="10" fill="${c.body}"/><rect x="51" y="36" width="38" height="66" rx="4" fill="${c.screen}"/><rect x="56" y="44" width="24" height="9" rx="4.5" fill="${c.mine}"/><rect x="60" y="58" width="24" height="9" rx="4.5" fill="${c.theirs}"/><rect x="56" y="72" width="18" height="9" rx="4.5" fill="${c.mine}"/></g>
<path d="M108 80h44" fill="none" stroke="${c.link}" stroke-width="3.5" stroke-linecap="round" stroke-dasharray="0.1 9"/>
<path d="M222 62V14" stroke="${c.rod}" stroke-width="6" stroke-linecap="round"/><rect x="216" y="52" width="12" height="12" rx="2" fill="${c.base}"/>
<rect x="164" y="62" width="72" height="46" rx="8" fill="${c.body}"/><rect x="172" y="70" width="38" height="24" rx="3" fill="${c.glass}"/><path d="M177 78h22M177 86h14" stroke="#F3A46B" stroke-width="3" stroke-linecap="round"/><circle cx="224" cy="76" r="3.5" fill="#F3A46B"/><circle cx="224" cy="92" r="3.5" fill="#8AC6A7"/>
<g fill="none" stroke="${c.waves}" stroke-width="3" stroke-linecap="round"><path d="M236 18q10 12 0 24"/><path d="M246 12q15 18 0 36"/></g></svg>`;
}

function map(c) {
  const [w, h] = [400, 112];
  const antennas = [[62, 34], [128, 72], [176, 26], [236, 84], [262, 40], [318, 62], [364, 28], [30, 84]];
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${h}"><rect width="${w}" height="${h}" fill="${c.land}"/>
<path d="M-10 80C80 66 120 104 220 90S340 50 410 62V122H-10z" fill="${c.hills}"/>
<path d="M248 -10C200 28 296 46 232 70S144 96 176 122" fill="none" stroke="${c.river}" stroke-width="8" stroke-linecap="round"/>
<g fill="none" stroke="${c.roads}" stroke-width="3"><path d="M-10 34C120 24 240 46 410 22"/><path d="M80 -10C112 44 40 68 96 122"/><path d="M-10 100C160 78 280 100 410 86"/><path d="M330 -10C300 40 350 70 336 122"/></g>
${antennas.map(([x, y]) => `<circle cx="${x}" cy="${y}" r="13" fill="${c.halo}" opacity=".2"/><circle cx="${x}" cy="${y}" r="5.5" fill="#F3A46B" stroke="${c.ring}" stroke-width="2"/>`).join("\n")}</svg>`;
}

async function draw(svg, width, target) {
  mkdirSync(dirname(target), { recursive: true });
  const image = sharp(Buffer.from(svg), { density: 600 }).resize({ width: Math.round(width) });
  await (target.endsWith(".webp") ? image.webp({ lossless: true }) : image.png({ compressionLevel: 9, palette: true })).toFile(target);
  console.log(relative(ROOT, target));
}

async function write(name, svg, width) {
  const imageset = join(ROOT, `overlay/ios/Assets.xcassets/${name}.imageset`);
  const images = [];
  for (const scale of [2, 3]) {
    const filename = `${name}@${scale}x.png`;
    await draw(svg, width * scale, join(imageset, filename));
    images.push({ idiom: "universal", filename, scale: `${scale}x` });
  }
  writeFileSync(join(imageset, "Contents.json"), JSON.stringify({ images, info: { author: "xcode", version: 1 } }, null, 2) + "\n");
  for (const [density, scale] of [["mdpi", 1], ["hdpi", 1.5], ["xhdpi", 2], ["xxhdpi", 3]]) {
    await draw(svg, width * scale, join(ROOT, `overlay/android/res/drawable-${density}/${name}.webp`));
  }
}

for (const mode of ["light", "dark"]) {
  const suffix = mode === "dark" ? "_dark" : "";
  await write(`passmot_antenne_kit${suffix}`, kit(KIT[mode]), 234);
  await write(`passmot_antenne_carte${suffix}`, map(MAP[mode]), 400);
}
