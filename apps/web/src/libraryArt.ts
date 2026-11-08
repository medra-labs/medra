import { siGmail, siGooglecalendar, siGooglemaps, siInstagram, siSpotify, siTelegram, siWhatsapp, siYoutube } from "simple-icons";

// The screens of the library's phones that are drawn by hand, after what the best apps of each kind look like (docs/local, from
// Pinterest): a big expressive face for a mood, dot grids for a habit, a counted row of drops for water, a glowing orb for
// breathing, a dark card list for a workout, the temperature as the headline, digits for a countdown. Each is a small HTML page
// in an iframe with its own palette; the values are generic.
const base = (bg: string, ink: string, body: string, extra = "") => `<!doctype html><meta name="viewport" content="width=device-width"><style>
*{box-sizing:border-box;margin:0}html,body{height:100%}body{width:284px;height:100vh;overflow:hidden;background:${bg};color:${ink};font:500 14px/1.3 system-ui,-apple-system,"Segoe UI",sans-serif;-webkit-font-smoothing:antialiased}
.st{display:flex;justify-content:space-between;align-items:center;padding:12px 22px 0;font-size:12px;font-weight:600}.st i{width:52px;height:14px;border-radius:9px;background:#000;opacity:.9}
.pad{padding:14px 18px}${extra}</style><body><div class="st"><span>9:41</span><i></i></div>${body}</body>`;

const dots = (n: number, on: number, color: string) => Array.from({ length: n }, (_, i) => `<b style="background:${i < on ? color : "currentColor"};opacity:${i < on ? 1 : 0.14}"></b>`).join("");

const marks = [siWhatsapp, siGmail, siGooglecalendar, siGooglemaps, siTelegram, siSpotify, siYoutube, siInstagram];
const tile = (m: (typeof marks)[number]) => `<i style="background:#${m.hex}"><svg viewBox="0 0 24 24" width="26" height="26"><path d="${m.path}" fill="#fff"/></svg></i>`;
const wall = (body: string, extra = "") => base("linear-gradient(165deg,#2b3a67,#6b4a8f 45%,#e08a7a)", "#fff", body + `<div class="ic">${marks.map(tile).join("")}</div>`, `.ic{position:absolute;left:18px;right:18px;bottom:22px;display:grid;grid-template-columns:repeat(4,1fr);gap:14px 0;justify-items:center}.ic i{width:46px;height:46px;border-radius:13px;display:grid;place-items:center}${extra}`);

const swatches = Array.from({ length: 24 }, (_, i) => ({ h: (i * 67) % 360, s: 40 + ((i * 13) % 40), l: 42 + ((i * 7) % 24) }));
const tileCss = `.mess{position:absolute;inset:34px 14px 0;display:grid;grid-template-columns:repeat(4,1fr);gap:16px 6px;align-content:start;justify-items:center}.mess i{width:46px;height:46px;border-radius:13px;display:block}`;
const swatch = (c: (typeof swatches)[number]) => `<i style="background:hsl(${c.h} ${c.s}% ${c.l}%)"></i>`;
const messy = base("linear-gradient(165deg,#3a3f4a,#4b4350)", "#fff", `<div class="mess">${swatches.map(swatch).join("")}</div>`, tileCss + `.mess i:nth-child(3n){border-radius:50%}.mess i:nth-child(5n){transform:translateY(8px) rotate(-4deg)}`);
const byColour = base("linear-gradient(165deg,#3a3f4a,#4b4350)", "#fff", `<div class="mess">${[...swatches].sort((a, b) => a.h - b.h).map(swatch).join("")}</div>`, tileCss);
const bare = (m: (typeof marks)[number]) => `<i><svg viewBox="0 0 24 24" width="40" height="40"><path d="${m.path}" fill="#${m.hex}"/></svg></i>`;
const mini = (m: (typeof marks)[number]) => `<svg viewBox="0 0 24 24" width="15" height="15"><path d="${m.path}" fill="#${m.hex}"/></svg>`;
// A home like the ones he saves: dark, big pictures of what the person loves, the apps' own marks with no tile, a folder, a search pill.
const mine = base("#0d0d10", "#fff", `<div class="pic" style="margin:14px 14px 0;height:150px;background:url(/photos/night.jpg) center/cover"></div><div class="row"><div class="pic" style="height:130px;background:url(/photos/cinema.jpg) center/cover"></div><div class="ic2">${[siSpotify, siInstagram, siWhatsapp, siYoutube].map(bare).join("")}</div></div><div class="row2"><div class="fold">${[siGmail, siTelegram, siGooglemaps, siGooglecalendar].map(mini).join("")}</div></div><div class="srch">Search</div>`, `.pic{border-radius:24px;box-shadow:0 8px 22px #0008}.row{display:grid;grid-template-columns:1.1fr 1fr;gap:14px;margin:14px 14px 0;align-items:center}.ic2{display:grid;grid-template-columns:1fr 1fr;gap:10px;justify-items:center}.row2{margin:14px 14px 0;display:flex}.fold{width:62px;height:62px;border-radius:18px;background:#ffffff1c;display:grid;grid-template-columns:1fr 1fr;place-items:center;padding:12px}.srch{position:absolute;left:50%;bottom:18px;transform:translateX(-50%);padding:7px 22px;border-radius:999px;background:#ffffff24;font-size:12px;color:#ffffffb0}`);

// Light, quiet: one big clock, one line of the person's own, a few bare marks.
const calm = base("#f4f1ea", "#1c1b19", `<div class="pad" style="margin-top:46px"><p style="font-size:13px;opacity:.55">Tuesday 10 November</p><div style="font-size:92px;font-weight:200;letter-spacing:-.05em;line-height:1;margin-top:4px">9:41</div></div><p style="margin:22px 18px 0;font-size:17px;opacity:.8">Call the dentist</p><div class="cb">${[siWhatsapp, siSpotify, siGmail, siGooglemaps].map(bare).join("")}</div>`, `.cb{position:absolute;left:30px;right:30px;bottom:34px;display:flex;justify-content:space-between}.cb i{display:grid;place-items:center}`);

export const art: Record<string, string> = {
  "piece-clock": wall(`<div class="pad" style="margin-top:30px"><p style="font-size:13px;opacity:.8">Tuesday 10 November</p><div style="font-size:84px;font-weight:200;letter-spacing:-.05em;line-height:1;margin-top:4px">9:41</div></div>`),
  "piece-image": wall(`<div style="margin:18px 18px 0;height:176px;border-radius:24px;background:url(/photos/coast.jpg) center/cover;box-shadow:0 10px 26px #0005"></div>`),
  "prompt-tidy-home-before": messy,
  "prompt-my-home-before": messy,
  "prompt-my-home": mine,
  "prompt-calm-home-before": messy,
  "prompt-calm-home": calm,
  "prompt-colour-home-before": messy,
  "prompt-colour-home": byColour,
  "prompt-tidy-home": wall(`<div class="pad" style="margin-top:22px;display:flex;justify-content:space-between;align-items:flex-end"><div style="font-size:54px;font-weight:200;letter-spacing:-.05em;line-height:1">9:41</div><div style="text-align:right"><div style="font-size:11px;opacity:.75">Water</div><div style="font-size:34px;font-weight:300;line-height:1">6</div></div></div><div style="margin:16px 18px 0;padding:14px 16px;border-radius:20px;background:#ffffff26;font-size:15px;font-weight:600">Call the dentist</div>`),
  "piece-counter": wall(`<div class="pad" style="margin-top:34px"><p style="font-size:14px;opacity:.8">Water</p><div style="font-size:96px;font-weight:200;letter-spacing:-.05em;line-height:1;margin-top:2px">6</div></div>`),
  "piece-text": wall(`<div class="pad" style="margin-top:34px"><div style="font-size:30px;font-weight:650;line-height:1.1;letter-spacing:-.02em">Call the<br>dentist</div></div>`),
  live: base("linear-gradient(180deg,#0f1630,#1d2a5a 60%,#3b3f86)", "#fff", `<div class="pad"><h1 style="font-size:26px;line-height:1.1;letter-spacing:-.02em;margin-top:8px;font-weight:650">Today</h1></div><div class="lc"><b>✦</b><div><b>Notes</b><span>3 new</span></div></div><div class="lc"><b>☁</b><div><b>News</b><span>Updated 9:30</span></div></div><div class="lc"><b>✎</b><div><b>Reminders</b><span>2 left</span></div></div><div class="lc"><b>◷</b><div><b>Calendar</b><span>2 events today</span></div></div><div class="lc"><b>☀</b><div><b>Weather</b><span>19°, clear</span></div></div>`, `.lc{display:flex;gap:12px;align-items:center;margin:0 14px 10px;padding:14px;border-radius:18px;background:#ffffff17}.lc>b{width:34px;height:34px;border-radius:50%;display:grid;place-items:center;background:#ffffff22}.lc div b{display:block;font-size:14px}.lc span{font-size:12px;opacity:.6}`),
  filled: base("linear-gradient(180deg,#fffaf0,#fdeccd)", "#2b2112", `<div class="pad"><h1 style="font-size:28px;letter-spacing:-.03em;font-weight:650;margin-top:8px">Morning</h1></div><div class="fc"><small>08:00</small><b>Stretch</b><span>10 min</span></div><div class="fc"><small>09:30</small><b>Stand-up</b><span>Room 4</span></div><div class="fc"><small>13:00</small><b>Groceries</b><span>On the way home</span></div><div class="fc"><small>17:00</small><b>Review notes</b><span>45 min</span></div><div class="fc"><small>20:30</small><b>Dinner</b><span>Home</span></div>`, `.fc{margin:0 14px 10px;padding:14px;border-radius:18px;background:#fff}.fc small{font-size:11px;opacity:.5}.fc b{display:block;font-size:16px;margin-top:2px}.fc span{font-size:12px;opacity:.55}`),
  canvas: base("#f4f4f2", "#1d1d1b", `<div class="pad"><h1 style="font-size:28px;letter-spacing:-.03em;font-weight:650;margin-top:8px">Reading</h1></div><div style="display:grid;grid-template-columns:1.3fr 1fr;gap:10px;margin:0 14px"><i style="height:120px;border-radius:20px;background:#ffd6a8"></i><i style="height:120px;border-radius:20px;background:#bfe3d0"></i><i style="height:84px;border-radius:20px;background:#cfd8ff"></i><i style="height:84px;border-radius:20px;background:#ffc9d6"></i><i style="height:70px;border-radius:20px;background:#e6dcff"></i><i style="height:70px;border-radius:20px;background:#fff0b8"></i></div>`),

  mood: base("#f6c945", "#1b1408", `
<div class="pad" style="text-align:center"><p style="font-size:12px;font-weight:600;opacity:.7;margin-top:6px">Tuesday, 10 Nov</p><p style="font-size:20px;font-weight:800;margin-top:2px">Today</p></div>
<svg viewBox="0 0 140 90" class="face"><ellipse cx="44" cy="22" rx="9" ry="13" fill="#1b1408"/><ellipse cx="96" cy="22" rx="9" ry="13" fill="#1b1408"/><path d="M34 54 Q70 84 106 54" fill="none" stroke="#1b1408" stroke-width="9" stroke-linecap="round"/></svg>
<p class="mood">Happy</p>
<div class="sheet"><div class="tabs"><b>This week</b><span>Insights</span><span>This month</span></div>
<div class="wk">${["M", "T", "W", "T", "F", "S", "S"].map((d, i) => `<span>${d}<em class="${i === 2 ? "a" : i === 3 ? "h" : ""}">${i === 2 ? "<svg viewBox='0 0 24 24'><path d='M5 8 L10 10 M19 8 L14 10' stroke='#1b1408' stroke-width='2' stroke-linecap='round'/><circle cx='9' cy='12' r='1.6' fill='#1b1408'/><circle cx='15' cy='12' r='1.6' fill='#1b1408'/><path d='M8 18 Q12 14 16 18' fill='none' stroke='#1b1408' stroke-width='2' stroke-linecap='round'/></svg>" : i === 3 ? "<svg viewBox='0 0 24 24'><circle cx='9' cy='10' r='1.6' fill='#1b1408'/><circle cx='15' cy='10' r='1.6' fill='#1b1408'/><path d='M7 14 Q12 20 17 14Z' fill='#1b1408'/></svg>" : ""}</em></span>`).join("")}</div>
<p class="note">You checked in 2 days this week</p></div>`,
    `.face{display:block;width:150px;margin:34px auto 0}.mood{text-align:center;font-size:40px;font-weight:850;letter-spacing:-.03em;margin-top:14px}
.sheet{position:absolute;left:12px;right:12px;bottom:14px;padding:14px 12px 12px;border-radius:24px;background:#fff}
.tabs{display:flex;justify-content:space-between;font-size:11px;opacity:.9;padding:0 4px}.tabs b{font-weight:800}.tabs span{opacity:.55}
.wk{display:flex;justify-content:space-between;margin-top:12px}.wk span{display:grid;justify-items:center;gap:5px;font-size:10px;opacity:1}.wk em{width:30px;height:30px;border-radius:10px;background:#eef0f2;display:grid;place-items:center}.wk em.a{background:#ee5a4c}.wk em.h{background:#f6c945;box-shadow:0 0 0 2px #1b1408}.wk em svg{width:22px}
.note{text-align:center;font-size:10px;opacity:.5;margin-top:10px}`),

  counter: base("#111114", "#f4f4f6", `
<div class="pad"><h1 style="font-size:24px;font-weight:650;letter-spacing:-.02em">Habits</h1></div>
${[["Read", "#6ee7a8", 44, "12"], ["Run", "#ffa94d", 30, "5"], ["Journal", "#b794ff", 38, "9"]].map(([n, c, on, s]) => `<div class="card"><div class="row"><span>${n}</span><span style="color:${c}">🔥 ${s}</span></div><div class="grid" style="color:#fff">${dots(70, Number(on), String(c))}</div></div>`).join("")}`,
    `.card{margin:0 14px 10px;padding:12px 14px;border-radius:18px;background:#1c1c21}.row{display:flex;justify-content:space-between;font-size:13px;margin-bottom:9px}
.grid{display:grid;grid-template-columns:repeat(14,1fr);gap:4px}.grid b{aspect-ratio:1;border-radius:3px;display:block}`),

  hydration: base("linear-gradient(180deg,#f4f9ff,#dcecff)", "#16304f", `
<div class="pad"><p style="font-size:12px;opacity:.6;margin-top:4px">Water today</p><h1 style="font-size:34px;line-height:1.05;letter-spacing:-.03em;font-weight:650;margin-top:2px">6 of 8<br>glasses</h1></div>
<div class="drops">${Array.from({ length: 8 }, (_, i) => `<svg viewBox="0 0 24 30" style="opacity:${i < 6 ? 1 : 0.28}"><path d="M12 2C7 10 4 14 4 19a8 8 0 0 0 16 0c0-5-3-9-8-17z" fill="${i < 6 ? "#4a9cff" : "#7aa7d9"}"/></svg>`).join("")}</div>
<div class="tank"><div class="wave"></div><div class="amt"><b>1,500</b><span>ml of 2,000</span></div></div>
<div class="adds"><span>+150</span><span class="hi">+250</span><span>+500</span></div>
<div class="log"><div><span>09:12</span><b>250 ml</b></div><div><span>11:40</span><b>500 ml</b></div><div><span>14:05</span><b>250 ml</b></div></div>`,
    `.drops{display:grid;grid-template-columns:repeat(8,1fr);gap:4px;padding:6px 18px 0}.drops svg{width:100%}
.tank{position:relative;margin:14px 18px 0;height:120px;border-radius:26px;overflow:hidden;background:#cfe3fb}
.wave{position:absolute;left:-10%;right:-10%;bottom:0;height:78%;background:linear-gradient(180deg,#5aa8ff,#2f7de8);border-radius:45% 45% 0 0/18% 18% 0 0}
.amt{position:absolute;inset:0;display:grid;place-content:center;text-align:center;color:#fff}.amt b{font-size:34px;font-weight:650;letter-spacing:-.02em}.amt span{font-size:12px;opacity:.85}
.log{margin:14px 18px 0;display:grid;gap:8px}.log div{display:flex;justify-content:space-between;font-size:13px;padding:0 4px}.log span{opacity:.55}.adds{display:flex;gap:8px;padding:14px 18px 0}.adds span{flex:1;text-align:center;padding:11px 0;border-radius:999px;background:#fff;font-weight:600}.adds .hi{background:#16304f;color:#fff}`),

  meditation: base("#070b1a", "#fff", `
<svg class="wave" viewBox="0 0 284 470" preserveAspectRatio="none"><defs><filter id="b" x="-30%" y="-30%" width="160%" height="160%"><feGaussianBlur stdDeviation="22"/></filter><linearGradient id="g1" x1="0" x2="1"><stop offset="0" stop-color="#3b6bff"/><stop offset="1" stop-color="#8a5cff"/></linearGradient><linearGradient id="g2" x1="0" x2="1"><stop offset="0" stop-color="#19c6c0"/><stop offset="1" stop-color="#3b6bff"/></linearGradient><linearGradient id="g3" x1="0" x2="1"><stop offset="0" stop-color="#ff7ab8"/><stop offset="1" stop-color="#8a5cff"/></linearGradient></defs>
<g filter="url(#b)"><path d="M-40 250 C40 160 120 330 200 240 S300 190 340 230 V520 H-40Z" fill="url(#g1)" opacity=".85"/><path d="M-40 310 C50 240 130 400 210 310 S300 280 340 300 V520 H-40Z" fill="url(#g2)" opacity=".8"/><path d="M-40 380 C60 330 140 450 230 380 S310 360 340 380 V520 H-40Z" fill="url(#g3)" opacity=".75"/></g></svg>
<div class="top"><p style="font-size:12px;opacity:.7">Evening</p><h1 style="font-size:30px;font-weight:300;letter-spacing:-.02em;margin-top:4px">Breathe</h1></div>
<div class="clock">4:30</div><div class="go">Pause</div>`,
    `.wave{position:absolute;inset:0;width:100%;height:100%}.top{position:relative;padding:38px 24px 0}.clock{position:absolute;left:0;right:0;bottom:120px;text-align:center;font-size:56px;font-weight:200;letter-spacing:-.04em}
.go{position:absolute;left:50%;bottom:44px;transform:translateX(-50%);padding:12px 34px;border-radius:999px;background:#ffffff26;backdrop-filter:blur(10px);font-weight:600;font-size:14px}`),

  workout: base("#0f0f12", "#f6f6f8", `
<div class="pad" style="display:flex;justify-content:space-between;align-items:center"><div><p style="font-size:12px;opacity:.55">Wednesday</p><h1 style="font-size:24px;font-weight:650;letter-spacing:-.02em">Push day</h1></div>
<svg width="54" height="54" viewBox="0 0 54 54"><circle cx="27" cy="27" r="22" fill="none" stroke="#2a2a30" stroke-width="6"/><circle cx="27" cy="27" r="22" fill="none" stroke="#ff6a2b" stroke-width="6" stroke-linecap="round" stroke-dasharray="104 138" transform="rotate(-90 27 27)"/><text x="27" y="31" text-anchor="middle" font-size="12" font-weight="700" fill="#fff">75%</text></svg></div>
${[["Bench press", "4 × 8", "60 kg", 1], ["Shoulder press", "3 × 10", "30 kg", 1], ["Incline dumbbell", "3 × 10", "22 kg", 0], ["Dips", "3 × 12", "body", 0], ["Triceps pushdown", "3 × 12", "25 kg", 0]].map(([n, s, w, d]) => `<div class="ex ${d ? "done" : ""}"><i>${d ? "✓" : ""}</i><div><b>${n}</b><span>${s}</span></div><em>${w}</em></div>`).join("")}
<div class="go">Start next set</div>`,
    `.ex{display:flex;align-items:center;gap:12px;margin:0 14px 8px;padding:12px 14px;border-radius:16px;background:#1b1b20}.ex i{width:22px;height:22px;border-radius:50%;border:2px solid #44444c;display:grid;place-items:center;font-size:12px;font-style:normal}
.ex.done i{background:#ff6a2b;border-color:#ff6a2b;color:#fff}.ex div{flex:1}.ex b{display:block;font-size:14px;font-weight:600}.ex span{font-size:12px;opacity:.55}.ex em{font-style:normal;font-weight:650;font-size:13px}
.go{margin:10px 14px 0;padding:13px;text-align:center;border-radius:999px;background:#ff6a2b;color:#fff;font-weight:650}`),

  weather: base("linear-gradient(180deg,#6aa9f5 0%,#a9cdf7 38%,#f6d9b8 100%)", "#fff", `
<div class="pad" style="text-align:center"><p style="font-size:13px;opacity:.9;margin-top:6px">Your city</p><div style="font-size:92px;font-weight:200;line-height:1;letter-spacing:-.05em;margin:4px 0 0 14px">19°</div><p style="font-size:15px;margin-top:2px">Clear and calm</p><p style="font-size:12px;opacity:.8;margin-top:2px">H 23°  L 12°</p></div>
<div class="hr">${["Now", "13", "14", "15", "16", "17"].map((h, i) => `<span><small>${h}</small><i>${["☀", "☀", "☀", "⛅", "⛅", "☀"][i]}</i><b>${[19, 21, 22, 23, 21, 19][i]}°</b></span>`).join("")}</div>
<div class="cards"><div><small>UV</small><b>3</b></div><div><small>Humidity</small><b>54%</b></div><div><small>Wind</small><b>8 km/h</b></div><div><small>Sunset</small><b>19:08</b></div></div>`,
    `.hr{display:flex;justify-content:space-between;margin:8px 14px 0;padding:10px 12px;border-radius:18px;background:#0e2f6a55;backdrop-filter:blur(8px)}.hr span{display:grid;justify-items:center;gap:4px;font-size:12px}.hr small{opacity:.8}.hr i{font-style:normal}
.cards{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin:8px 14px 0}.cards div{padding:10px 12px;border-radius:16px;background:#0e2f6a55}.cards small{display:block;font-size:11px;opacity:.8}.cards b{font-size:18px;font-weight:600}`),

  countdown: base("#0b0b0e", "#fff", `
<div class="pad"><p style="font-size:12px;opacity:.55;margin-top:6px">Trip</p><h1 style="font-size:20px;font-weight:600;margin-top:2px">24 days to go</h1></div>
<div class="dg"><div><b>24</b><small>days</small></div><i>:</i><div><b>06</b><small>hrs</small></div><i>:</i><div><b>12</b><small>min</small></div><i>:</i><div><b>45</b><small>sec</small></div></div>
<div class="grid" style="color:#fff">${dots(100, 76, "#fff")}</div>
<p style="padding:10px 18px;font-size:12px;opacity:.5">76 days since you started</p>`,
    `.dg{display:flex;align-items:flex-start;justify-content:space-between;padding:20px 18px 0}.dg b{display:block;font-size:40px;font-weight:300;letter-spacing:-.04em;line-height:1}.dg small{font-size:10px;opacity:.5}.dg i{font-style:normal;font-size:30px;font-weight:200;opacity:.35;margin-top:2px}.dg div{text-align:center}
.grid{display:grid;grid-template-columns:repeat(10,1fr);gap:7px;padding:26px 22px 0}.grid b{aspect-ratio:1;border-radius:50%;display:block}`),

  tracker: base("linear-gradient(180deg,#fbfaf7,#f1efe9)", "#1d1b16", `
<div class="pad"><p style="font-size:12px;opacity:.55;margin-top:4px">Weight</p><div style="display:flex;align-items:baseline;gap:8px;margin-top:2px"><span style="font-size:44px;font-weight:650;letter-spacing:-.04em">71.4</span><span style="font-size:16px;opacity:.6">kg</span><span class="chip">↓ 0.6</span></div></div>
<svg viewBox="0 0 284 150" style="width:100%;margin-top:4px"><defs><linearGradient id="g" x1="0" x2="0" y1="0" y2="1"><stop offset="0" stop-color="#34a37a" stop-opacity=".35"/><stop offset="1" stop-color="#34a37a" stop-opacity="0"/></linearGradient></defs>
<path d="M0 40 C40 38 50 60 90 58 S140 80 180 84 S240 100 284 108 V150 H0Z" fill="url(#g)"/><path d="M0 40 C40 38 50 60 90 58 S140 80 180 84 S240 100 284 108" fill="none" stroke="#34a37a" stroke-width="3.5" stroke-linecap="round"/><circle cx="284" cy="108" r="0"/><circle cx="268" cy="106" r="6" fill="#fff" stroke="#34a37a" stroke-width="3.5"/></svg>
<div class="tabs"><span>1W</span><span>1M</span><span class="on">3M</span><span>1Y</span></div>
<div class="two"><div><small>Lowest</small><b>71.4</b></div><div><small>Average</small><b>72.2</b></div></div>`,
    `.chip{padding:3px 9px;border-radius:999px;background:#34a37a22;color:#237a58;font-size:12px;font-weight:650}
.tabs{display:flex;gap:6px;margin:6px 18px 0}.tabs span{flex:1;text-align:center;padding:8px 0;border-radius:999px;font-size:12px;font-weight:600;opacity:.6}.tabs .on{background:#1d1b16;color:#fff;opacity:1}
.two{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin:14px 18px 0}.two div{padding:12px;border-radius:16px;background:#fff}.two small{display:block;font-size:11px;opacity:.55}.two b{font-size:20px}`),

  checklist: base("#f7f7f5", "#1d1d1b", `
<div class="pad"><h1 style="font-size:28px;font-weight:650;letter-spacing:-.03em;margin-top:6px">To buy</h1><p style="font-size:12px;opacity:.55;margin-top:2px">2 of 6 done</p><div class="bar"><i></i></div></div>
${[["Coffee", 1], ["Bread", 0], ["Batteries", 0], ["Stamps", 1], ["Milk", 0], ["Soap", 0]].map(([n, d]) => `<div class="it ${d ? "d" : ""}"><i>${d ? "✓" : ""}</i><span>${n}</span></div>`).join("")}
<div class="add">+ Add</div>`,
    `.bar{height:6px;border-radius:3px;background:#0001;margin-top:12px}.bar i{display:block;width:33%;height:100%;border-radius:3px;background:#2f6fed}
.it{display:flex;align-items:center;gap:12px;margin:0 14px 8px;padding:14px;border-radius:16px;background:#fff;font-size:15px}.it i{width:24px;height:24px;border-radius:50%;border:2px solid #cfcfca;display:grid;place-items:center;font-size:13px;font-style:normal;color:#fff}
.it.d{opacity:.5}.it.d span{text-decoration:line-through}.it.d i{background:#2f6fed;border-color:#2f6fed}.add{margin:10px 14px 0;padding:13px;text-align:center;border-radius:999px;background:#2f6fed;color:#fff;font-weight:650}`),
};
