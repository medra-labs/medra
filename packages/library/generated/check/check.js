import { _ as string, a as defineComponent, b as url, c as _enum, d as discriminatedUnion, f as lazy, g as partialRecord, h as object, i as defineAction, l as array, m as number, n as createLibrary, o as markReactive, p as literal$1, r as createParser, t as action$1, u as boolean, v as union, y as unknown } from "./dist-Bc5P4Lyv.js";
//#region ../contract/src/icon.ts
const Icon = _enum([
	"cloud-rain",
	"calendar-clock",
	"moon",
	"bell-ring",
	"repeat",
	"layout-grid",
	"user-plus",
	"notebook-text",
	"eye",
	"sun",
	"map-pin",
	"umbrella",
	"footprints",
	"clock",
	"check",
	"plug",
	"watch",
	"sliders",
	"file-text",
	"monitor",
	"lock",
	"pause",
	"play",
	"x",
	"user-minus",
	"undo",
	"smartphone",
	"bot",
	"zap",
	"cpu",
	"message-circle",
	"circle-help",
	"users",
	"compass",
	"arrow-up",
	"sparkles",
	"mic",
	"image",
	"git-branch",
	"list-filter",
	"arrow-left",
	"hand-fist",
	"plane",
	"graduation-cap",
	"search",
	"droplet",
	"wind",
	"smile",
	"dumbbell",
	"flame",
	"glass-water",
	"trending-up"
]);
const LeadIcon = Icon.exclude(["arrow-up"]);
//#endregion
//#region ../contract/src/pieces.ts
const Tone = _enum([
	"neutral",
	"ok",
	"warn",
	"danger",
	"local",
	"remote"
]);
const ColumnKind = _enum([
	"text",
	"number",
	"bar",
	"more",
	"less"
]);
const Better = _enum(["more", "less"]);
const Emphasis = _enum([
	"ghost",
	"soft",
	"solid"
]);
const Size = _enum([
	"sm",
	"md",
	"lg"
]);
const App = _enum([
	"whatsapp",
	"gmail",
	"calendar",
	"maps",
	"moodle",
	"telegram"
]);
const id = string().min(1).optional();
const time = string().regex(/^\d{2}:\d{2}$/);
const to = number().int().nonnegative().optional();
const image = url({ protocol: /^https$/ }).max(2048).optional();
const find = string().min(1).max(120).optional();
const SANDBOX_MAX = 12e4;
const ToolName = string().regex(/^(?:[a-z][a-z0-9_]{0,63}|network:(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63})$/);
const Piece = lazy(() => discriminatedUnion("type", [
	object({
		type: literal$1("text"),
		id,
		text: string(),
		muted: boolean().optional(),
		center: boolean().optional()
	}),
	object({
		type: literal$1("heading"),
		id,
		text: string(),
		level: union([literal$1(1), literal$1(2)]).optional(),
		center: boolean().optional()
	}),
	object({
		type: literal$1("stat"),
		id,
		label: string(),
		value: string(),
		note: string().optional(),
		delta: string().optional(),
		goal: number().positive().optional(),
		better: Better.optional(),
		variant: _enum([
			"plain",
			"bar",
			"ring",
			"trend"
		]).optional(),
		emphasis: Emphasis.optional(),
		size: Size.optional(),
		vs: string().optional(),
		values: array(number()).min(2).optional()
	}),
	object({
		type: literal$1("badge"),
		id,
		text: string(),
		tone: Tone.optional()
	}),
	object({
		type: literal$1("button"),
		id,
		label: string(),
		to,
		kind: _enum(["solid", "soft"]).optional()
	}),
	object({
		type: literal$1("progress"),
		id,
		label: string(),
		value: number().min(0).max(1)
	}),
	object({
		type: literal$1("row"),
		id,
		title: string(),
		text: string().optional(),
		meta: string().optional(),
		tone: Tone.optional(),
		to,
		app: App.optional(),
		icon: LeadIcon.optional(),
		photo: string().optional(),
		image,
		find,
		lead: _enum([
			"picture",
			"icon",
			"figure"
		]).optional(),
		emphasis: Emphasis.optional(),
		size: Size.optional()
	}),
	object({
		type: literal$1("callout"),
		id,
		title: string(),
		text: string().optional(),
		tone: Tone.optional(),
		app: App.optional(),
		variant: _enum([
			"title",
			"quiet",
			"tinted"
		]).optional(),
		emphasis: Emphasis.optional(),
		size: Size.optional()
	}),
	object({
		type: literal$1("choice"),
		id,
		label: string(),
		options: array(string()).min(2),
		selected: number().int().nonnegative()
	}),
	object({
		type: literal$1("chat"),
		id,
		messages: array(object({
			from: _enum(["you", "other"]),
			name: string().optional(),
			text: string(),
			time: string().optional(),
			draft: boolean().optional(),
			agent: boolean().optional(),
			icon: Icon.optional()
		})).min(1)
	}),
	object({
		type: literal$1("hero"),
		id,
		icon: Icon,
		title: string(),
		text: string().optional(),
		scene: _enum(["rain", "night"]).optional()
	}),
	object({
		type: literal$1("timeline"),
		id,
		from: time,
		to: time,
		lanes: array(object({
			label: string(),
			start: time,
			end: time,
			tone: Tone.optional()
		})).min(1)
	}),
	object({
		type: literal$1("bars"),
		id,
		label: string().optional(),
		values: array(number().min(0)).min(1),
		labels: array(string()).optional(),
		highlight: number().int().nonnegative().optional(),
		goal: number().positive().optional(),
		max: number().positive().optional(),
		unit: string().optional(),
		scores: array(number().min(0).max(1)).optional()
	}),
	object({
		type: literal$1("note"),
		id,
		title: string(),
		lines: array(object({
			text: string(),
			changed: boolean().optional()
		})).min(1)
	}),
	object({
		type: literal$1("table"),
		id,
		columns: array(string()).min(1),
		rows: array(array(string())),
		caption: string().optional(),
		kinds: array(ColumnKind).optional(),
		highlight: number().int().nonnegative().optional(),
		cards: boolean().optional(),
		fold: number().int().positive().optional()
	}),
	object({
		type: literal$1("line"),
		id,
		label: string().optional(),
		values: array(number()).min(2),
		labels: array(string()).optional(),
		unit: string().optional()
	}),
	object({
		type: literal$1("tabs"),
		id,
		options: array(object({
			label: string(),
			to,
			selected: boolean().optional()
		})).min(2),
		selected: to
	}),
	object({
		type: literal$1("carousel"),
		id,
		variant: _enum([
			"poster",
			"tiles",
			"list",
			"versus",
			"lead",
			"steps"
		]).optional(),
		items: array(object({
			title: string(),
			text: string().optional(),
			meta: string().optional(),
			icon: LeadIcon.optional(),
			photo: string().optional(),
			image,
			find,
			selected: boolean().optional(),
			to
		})).min(2),
		selected: to,
		size: Size.optional()
	}),
	object({
		type: literal$1("checklist"),
		id,
		items: array(object({
			text: string(),
			done: boolean().optional()
		})).min(1),
		ticked: array(string()).optional()
	}),
	object({
		type: literal$1("compare"),
		id,
		columns: array(string()).min(2).max(3),
		rows: array(object({
			label: string(),
			values: array(string()),
			best: number().int().nonnegative().optional(),
			better: Better.optional()
		})).min(1),
		verdict: array(string()).min(1).max(3).optional(),
		fold: number().int().positive().optional()
	}),
	object({
		type: literal$1("form"),
		id,
		fields: array(discriminatedUnion("kind", [
			object({
				kind: literal$1("select"),
				label: string(),
				value: string()
			}),
			object({
				kind: literal$1("text"),
				label: string(),
				value: string()
			}),
			object({
				kind: literal$1("slider"),
				label: string(),
				value: number(),
				min: number(),
				max: number(),
				unit: string().optional()
			}),
			object({
				kind: literal$1("switch"),
				label: string(),
				on: boolean()
			})
		])).min(1)
	}),
	object({
		type: literal$1("ask"),
		id,
		text: string(),
		typing: boolean().optional()
	}),
	object({
		type: literal$1("chips"),
		id,
		options: array(object({
			label: string(),
			to,
			selected: boolean().optional()
		})).min(2),
		selected: to
	}),
	object({
		type: literal$1("profile"),
		id,
		name: string(),
		role: string(),
		icon: Icon.optional(),
		back: to,
		voice: string().optional(),
		text: string().optional(),
		tags: array(string()).optional(),
		facts: array(object({
			icon: Icon,
			text: string()
		})).optional(),
		actions: array(object({
			icon: Icon,
			label: string(),
			to,
			primary: boolean().optional()
		})).optional(),
		status: _enum([
			"working",
			"paused",
			"idle"
		]).optional(),
		small: boolean().optional()
	}),
	object({
		type: literal$1("route"),
		id,
		hops: array(object({
			label: string(),
			detail: string(),
			where: _enum(["local", "remote"])
		})).min(1)
	}),
	object({
		type: literal$1("photo"),
		id,
		name: string().min(1).optional(),
		image,
		find,
		alt: string().optional(),
		ratio: _enum([
			"wide",
			"square",
			"cover"
		]).optional(),
		title: string().optional(),
		sub: string().optional()
	}).refine((p) => p.name !== void 0 || p.image !== void 0 || p.find !== void 0, {
		message: "A photo needs a name, an image or a find",
		path: ["name"]
	}),
	object({
		type: literal$1("meter"),
		id,
		rows: array(object({
			label: string(),
			max: number().positive(),
			items: array(object({
				name: string(),
				value: number().min(0),
				text: string(),
				score: number().min(0).max(1).optional()
			})).min(1)
		})).min(1)
	}),
	object({
		type: literal$1("metric"),
		id,
		label: string(),
		value: string(),
		unit: string().optional(),
		note: string().optional(),
		score: number().min(0).max(1).optional(),
		values: array(number().min(0)).min(2),
		labels: array(string()).optional(),
		scores: array(number().min(0).max(1)).optional(),
		max: number().positive().optional(),
		goal: number().positive().optional(),
		highlight: number().int().nonnegative().optional(),
		low: number().int().nonnegative().optional(),
		variant: _enum(["bars", "line"]).optional(),
		emphasis: Emphasis.optional(),
		size: Size.optional()
	}),
	object({
		type: literal$1("search"),
		id,
		text: string()
	}),
	object({
		type: literal$1("threads"),
		id,
		items: array(object({
			title: string(),
			text: string(),
			agent: string(),
			icon: Icon,
			time: string(),
			unread: number().int().positive().optional(),
			working: boolean().optional(),
			to
		})).min(1)
	}),
	object({
		type: literal$1("ring"),
		id,
		value: number().min(0).max(1),
		label: string(),
		sub: string().optional(),
		score: number().min(0).max(1).optional()
	}),
	object({
		type: literal$1("scale"),
		id,
		labels: array(string()).min(2).max(5)
	}),
	object({
		type: literal$1("days"),
		id,
		items: array(object({
			label: string(),
			day: string(),
			free: number().int().nonnegative(),
			to
		})).min(2),
		selected: number().int().nonnegative().optional(),
		max: number().int().positive().optional()
	}),
	object({
		type: literal$1("slots"),
		id,
		items: array(object({
			label: string(),
			taken: boolean().optional(),
			to
		})).min(2),
		selected: number().int().nonnegative().optional()
	}),
	object({
		type: literal$1("map"),
		id,
		image: string().min(1),
		pins: array(object({
			x: number().min(0).max(100),
			y: number().min(0).max(100),
			label: string(),
			to
		})).min(1),
		selected: number().int().nonnegative().optional(),
		title: string().optional(),
		sub: string().optional()
	}),
	object({
		type: literal$1("calendar"),
		id,
		values: array(number().min(0).max(1)).min(28).max(31),
		first: number().int().min(0).max(6),
		label: string().optional(),
		weekdays: array(string()).length(7).optional(),
		today: number().int().nonnegative().optional(),
		scores: array(number().min(0).max(1)).optional(),
		off: array(number().int().nonnegative()).optional()
	}),
	object({
		type: literal$1("tags"),
		id,
		options: array(string()).min(1),
		picked: array(string()).optional()
	}),
	object({
		type: literal$1("shortcut"),
		id,
		app: string().min(1).max(80),
		text: string().max(200).optional()
	}),
	object({
		type: literal$1("sandbox"),
		id,
		html: string().min(1).max(SANDBOX_MAX),
		title: string().optional(),
		height: number().min(40).max(2e3).optional(),
		layout: _enum([
			"box",
			"full",
			"background"
		]).optional(),
		tools: array(ToolName).max(16).optional()
	}),
	object({
		type: literal$1("card"),
		id,
		title: string().optional(),
		app: App.optional(),
		children: array(Piece)
	}),
	object({
		type: literal$1("group"),
		id,
		layout: _enum(["column", "row"]).optional(),
		children: array(Piece)
	}),
	object({
		type: literal$1("detail"),
		id,
		children: array(Piece),
		selected: to
	})
]));
const Page = object({
	type: literal$1("page"),
	title: string().optional(),
	blocks: array(Piece)
});
//#endregion
//#region ../contract/src/scenario.ts
const Step = object({
	time: string().regex(/^\d{2}:\d{2}$/),
	caption: string().min(1),
	why: string().optional(),
	trace: array(string()).optional(),
	aurora: boolean().optional(),
	badges: partialRecord(App, number().int().positive()).optional(),
	page: Page,
	sheet: object({
		close: number().int().nonnegative(),
		blocks: Page.shape.blocks.min(1)
	}).optional()
});
object({
	id: string().min(1),
	title: string().min(1),
	icon: Icon,
	summary: string().min(1),
	tour: array(number().int().nonnegative()).min(1),
	steps: array(Step).min(1)
});
//#endregion
//#region ../contract/src/actions.ts
const OpenParams = object({
	title: string().min(1),
	what: string().min(1),
	context: unknown().optional()
});
//#endregion
//#region ../contract/src/figures.ts
const NUMBER = /[-−+]?\d(?:[\d.,]|[   ](?=\d{3}(?!\d)))*/;
/** The number a cell holds, read the way people write it in Spanish or English, or null when it holds none. */
function readFigure(text) {
	const m = text.match(NUMBER);
	if (!m) return null;
	let run = m[0].replace(/[   ]/g, "").replace("−", "-").replace(/[.,]+$/, "");
	const dots = (run.match(/\./g) ?? []).length;
	const commas = (run.match(/,/g) ?? []).length;
	if (dots && commas) {
		const decimal = run.lastIndexOf(".") > run.lastIndexOf(",") ? "." : ",";
		run = run.split(decimal === "." ? "," : ".").join("").replace(",", ".");
	} else if (dots + commas > 1) run = run.replace(/[.,]/g, "");
	else if (dots + commas === 1) {
		const [whole, part] = run.split(/[.,]/);
		run = part.length === 3 && /^[-+]?[1-9]\d{0,2}$/.test(whole) ? whole + part : `${whole}.${part}`;
	}
	const n = Number(run);
	return Number.isFinite(n) ? n : null;
}
const UNIT = /^(?:[\p{L}%°€$£¥/.²³·]+(?: [\p{L}%°€$£¥/.²³·]+)?)?$/u;
const UNIT_MAX = 8;
/** True when a cell reads as a figure: a number, maybe a range, with at most a short unit around it. */
function isFigure(text) {
	const t = text.trim();
	const m = t.match(/^[~≈<>±]?\s*[€$£]?\s*/);
	const rest = t.slice(m?.[0].length ?? 0);
	const n = rest.match(NUMBER);
	if (!n || n.index !== 0) return false;
	let tail = rest.slice(n[0].length).trim();
	const range = tail.match(/^[–-]\s*\d[\d.,]*/);
	if (range) tail = tail.slice(range[0].length).trim();
	return tail.length <= UNIT_MAX && UNIT.test(tail);
}
const NOTE = /,\s|;\s?|\s\(|\s[·—–-]\s/;
/** A value that starts with a figure, split into the figure and the words after it, or null when it does not start with one. */
function leadFigure(text) {
	const t = text.trim();
	if (isFigure(t)) return {
		figure: t,
		note: ""
	};
	const m = t.match(NOTE);
	if (!m || m.index === void 0) return null;
	const figure = t.slice(0, m.index).trim();
	if (!isFigure(figure)) return null;
	const note = t.slice(m.index + m[0].length).trim();
	return {
		figure,
		note: m[0].includes("(") ? note.replace(/\)$/, "") : note
	};
}
/** The unit around a figure ("mAh", "€", "M km"), lower-cased and without spaces; empty when it has none. */
function unitOf(figure) {
	return figure.replace(new RegExp(NUMBER.source, "g"), "").replace(/[~≈<>±–\-\s]/g, "").toLowerCase();
}
/**
* Whether a row of a comparison draws bars, and which way is better. Every value has to start with a figure, all in one
* unit; words after it ("3.349 mAh, carga lenta") stay beside the bar as its note. The direction is `better` when the
* model gave it, or else read from `best`: a winner holding the most means more is better, the least means less. Null
* when the row is words.
*/
function compareRow(row) {
	const lead = row.values.map(leadFigure);
	if (lead.length < 2 || lead.some((l) => l === null)) return null;
	const split = lead;
	if (new Set(split.map((l) => unitOf(l.figure)).filter((u) => u !== "")).size > 1) return null;
	let better = row.better;
	if (!better) {
		const vs = split.map((l) => readFigure(l.figure));
		const best = row.best === void 0 ? void 0 : vs[row.best];
		if (best === void 0) return null;
		const others = vs.filter((_, i) => i !== row.best);
		if (others.every((v) => best > v)) better = "more";
		else if (others.every((v) => best < v)) better = "less";
		else return null;
	}
	return {
		better,
		figures: split.map((l) => l.figure),
		notes: split.map((l) => l.note)
	};
}
//#endregion
//#region src/descriptions.ts
const descriptions = {
	text: "A line or paragraph of plain text",
	heading: "A title; level 1 is the page title, 2 a section",
	stat: "One figure with its label. Put the unit inside value (\"6.9 h\"). A bare figure says little: give a goal on value's scale, drawn as a bar against it, or values, its history, for variant trend. delta is the change and vs what it is compared with (\"la semana pasada\"); better (more or less) says which way is good. variant ring only for a share of a whole (\"73 %\")",
	badge: "A short label; tone only when the colour means something",
	button: "A button. Its action says what happens when it is pressed",
	progress: "A labelled bar; value from 0 to 1",
	row: "A line with a title, optional detail and time, and the app or icon it comes from. find is the exact thing to show a small picture of, in 2 to 6 words; image is an https link, only one a tool returned, and wins over find. lead is what starts it: its picture, its icon, or figure, which sets meta large (a time, a price)",
	callout: "Something that needs attention, with a tone and the app it comes from. variant quiet keeps the tone in a mark, tinted also tints the ground for what is at stake; size sm fits it in one line",
	choice: "A setting with two or more options; selected is the index of the current one. Give it a $variable to keep the pick on the page",
	chat: "A conversation: messages from the person or from someone else, drafts included",
	hero: "A large opening block with an icon, a title and a scene (rain or night)",
	timeline: "Time lanes between two times, for what happens when",
	bars: "Bars over time or categories. Always give a label for every bar. goal is a value on the same scale, highlight the index of the bar that matters",
	note: "A titled note whose lines can be marked as changed",
	table: "Rows and columns. kinds has one per column: number sets it right, bar draws each amount as a bar, more or less colour it from worse to better (more or less is better). highlight is the index of a row to mark, cards shows each row as a small card, fold how many rows show before the rest fold away",
	line: "A line chart of values over labels",
	tabs: "Two or more tabs. selected is the index of the chosen one; give it a $variable and the tap changes the variable",
	carousel: "Items to browse sideways, as posters, tiles, a list, a versus, lead (the first in front, for which one to get) or steps (numbered, in order). An item's find is the exact thing to show a picture of; its image is an https link, only one a tool returned, and wins over find. selected is the index of the picked item; give it a $variable and tapping an item sets the variable",
	checklist: "Items the person ticks. ticked holds the texts of the ticked items; give it a $variable and every tick changes the variable. Without one the ticks are lost when the screen closes",
	compare: "Two or three options side by side across rows. A row whose values each start with a figure, maybe followed by a comma and a few words, draws them as bars; better says whether more or less wins. A row of words marks its winner with best, its index. verdict is one line, or one per option on when to pick it (\"si grabas mucho vídeo\"). fold is how many rows show before the rest fold away. Any other summary goes in a Text after it",
	form: "Fields to fill: select, text, slider or switch. A field's value (or on, for a switch) can be a $variable: the field shows it and writes the person's change back",
	ask: "The line where the person asks the assistant; typing shows it being written",
	chips: "Short options to pick from. selected is the index of the chosen one; give it a $variable and the tap changes the variable",
	profile: "An agent or person: name, role, voice, tags, facts and actions",
	route: "Where each step ran, on the phone (local) or hosted (remote)",
	photo: "A picture of the exact thing described in find, which the app looks up. image is an https link, only one a tool returned. Never invent a link",
	meter: "Rows of measured items, each with a value and a score from 0 to 1",
	metric: "A figure with its history. value is the number only (\"6.9\") and unit goes in unit (\"h\"), never both in value. values and labels are the history behind it, drawn as bars or, with variant line, as a line; goal is on the same scale",
	search: "A search field showing a query",
	threads: "A list of conversations with agents, with unread counts",
	ring: "A ring that shows a share from 0 to 1 with a label",
	scale: "A scale of two to five labels, low to high",
	days: "Days with how many slots are free; selected can be a $variable",
	slots: "Time slots, some already taken; selected can be a $variable",
	map: "A named map with pins placed in percent from the top left",
	calendar: "A month as a grid of days. values holds one share from 0 to 1 per day of the month (1 is done), first is the weekday of day 1 from 0 (Monday) to 6, today the index of today, scores colour a day on the better-or-worse scale, off marks days that are not due",
	sandbox: "A free-form part where no other piece can do it: html is a fragment of HTML, CSS and JS that runs in a sandbox, Medra's look as CSS variables and window.medra as its only bridge (docs/SANDBOX.md). tools names what it uses, from the same tools agents have (\"weather\", \"app_add\") or \"network:<host>\" for an https host it fetches directly; the person allows each one, and with none it reaches nothing outside. Scripts are always inline. layout box sits in the screen (height in dp), full takes the whole screen, background sits behind the other pieces. title says what it is for people who cannot see it",
	tags: "Short options the person can pick several of. picked holds the texts picked; give it a $variable",
	shortcut: "One of the person's own apps as a card with its icon and name that opens it. app is its id, as app_make, app_update or app_data said it. text is an optional line on why to open it now. Only for an app the person has, never for the phone's apps (whatsapp, gmail) and never for one not made yet"
};
//#endregion
//#region src/library.ts
const def = (s) => s.def;
function strip(s) {
	const d = def(s);
	if (d.type === "optional") return strip(d.innerType).optional();
	if (d.type === "array") {
		const out = array(strip(d.element));
		return d.checks?.length ? out.check(...d.checks) : out;
	}
	if (d.type === "object") return object(Object.fromEntries(Object.entries(d.shape).filter(([k, v]) => !hiddenProps.has(k) && !isStepIndex(k, v)).map(([k, v]) => [k, strip(v)])));
	if (d.type === "union") return s;
	return s;
}
const hiddenPieces = /* @__PURE__ */ new Set(["map"]);
const hiddenProps = /* @__PURE__ */ new Set(["photo"]);
const hiddenOn = { photo: /* @__PURE__ */ new Set(["name"]) };
const requiredOn = { photo: /* @__PURE__ */ new Set(["find"]) };
const isOptional = (s) => def(s).type === "optional";
function withItemAction(s) {
	const d = def(s);
	const shape = def(d.element).shape;
	const out = array(object({
		...shape,
		action: action$1().optional()
	}));
	return d.checks?.length ? out.check(...d.checks) : out;
}
const isStepIndex = (k, s) => k === "to" && isOptional(s);
const built = /* @__PURE__ */ new Map();
const leaves = [];
const pressed = /* @__PURE__ */ new Set(["button", "row"]);
const pressedLast = /* @__PURE__ */ new Set(["photo"]);
const pressedItems = { carousel: "items" };
const bound = {
	choice: /* @__PURE__ */ new Set(["selected"]),
	tabs: /* @__PURE__ */ new Set(["selected"]),
	chips: /* @__PURE__ */ new Set(["selected"]),
	carousel: /* @__PURE__ */ new Set(["selected"]),
	checklist: /* @__PURE__ */ new Set(["ticked"]),
	days: /* @__PURE__ */ new Set(["selected"]),
	slots: /* @__PURE__ */ new Set(["selected"]),
	tags: /* @__PURE__ */ new Set(["picked"])
};
const options = Piece.def.getter().options;
for (const o of options) {
	const type = def(o.shape.type).values[0];
	if (type === "card" || type === "group" || type === "detail" || hiddenPieces.has(type)) continue;
	const entries = Object.entries(o.shape).filter(([k, v]) => k !== "type" && k !== "id" && !hiddenProps.has(k) && !hiddenOn[type]?.has(k) && !isStepIndex(k, v)).map(([k, v]) => [k, requiredOn[type]?.has(k) && isOptional(v) ? def(v).innerType : v]);
	const shape = {};
	const required = entries.filter(([, v]) => !isOptional(v));
	const optional = entries.filter(([, v]) => isOptional(v));
	for (const [k, v] of required) shape[k] = strip(v);
	if (pressed.has(type)) shape.action = action$1().optional();
	const items = pressedItems[type];
	if (items && shape[items]) shape[items] = withItemAction(shape[items]);
	for (const [k, v] of optional) shape[k] = strip(v);
	if (pressedLast.has(type)) shape.action = action$1().optional();
	for (const k of bound[type] ?? []) markReactive(shape[k]);
	const name = type[0].toUpperCase() + type.slice(1);
	built.set(type, defineComponent({
		name,
		props: object(shape),
		description: descriptions[type],
		component: type
	}));
	leaves.push(type);
}
const leafRefs = () => leaves.map((t) => built.get(t).ref);
const Group = defineComponent({
	name: "Group",
	description: "Puts pieces side by side or one under another",
	props: object({
		children: array(union(leafRefs())),
		layout: _enum(["column", "row"]).optional()
	}),
	component: "group"
});
const detailSelected = number().int().nonnegative().optional();
markReactive(detailSelected);
const Detail = defineComponent({
	name: "Detail",
	description: "Shows only the child at the index in selected, and none while selected is empty. Give selected the same $variable as the Carousel, Tabs or Chips the person picks from, and tapping an option swaps what shows with no new message. Write the children in the order of the options",
	props: object({
		children: array(union([...leafRefs(), Group.ref])).min(1),
		selected: detailSelected
	}),
	component: "detail"
});
const Card = defineComponent({
	name: "Card",
	description: "A titled container; the app it comes from can be shown in its corner",
	props: object({
		children: array(union([
			...leafRefs(),
			Group.ref,
			Detail.ref
		])),
		title: string().optional(),
		app: _enum([
			"whatsapp",
			"gmail",
			"calendar",
			"maps",
			"moodle",
			"telegram"
		]).optional()
	}),
	component: "card"
});
const Reply = defineComponent({
	name: "Reply",
	description: "The whole answer: plain texts and screens one after another, with no frame",
	props: object({ children: array(union([
		...leafRefs(),
		Card.ref,
		Group.ref,
		Detail.ref
	])) }),
	component: "reply"
});
const components = [
	...leaves.map((t) => built.get(t)),
	Card,
	Group,
	Detail,
	Reply
];
const actions = [defineAction({
	name: "Open",
	description: "Opens a page about this one thing over the conversation, with back. title names it, what says what the page shows with the thing's own details, context carries the facts it must keep",
	params: OpenParams
})];
function medraLibrary(root = "Reply") {
	return createLibrary({
		components,
		root,
		actions
	});
}
//#endregion
//#region src/check.ts
const parser = createParser(medraLibrary().toJSONSchema());
let text = "";
for await (const chunk of process.stdin) text += chunk;
const parsed = parser.parse(text);
const sandboxes = [];
const unbarred = [];
const opens = [];
let openable = 0;
const literal = (a) => {
	if (!a || typeof a !== "object") return null;
	if (a.k === "Str" || a.k === "Num" || a.k === "Bool") return a.v;
	if (a.k === "Obj") return Object.fromEntries((a.entries ?? []).map(([k, v]) => [k, literal(v)]));
	if (a.k === "Arr") return (a.els ?? []).map(literal);
	return null;
};
const pictured = (x) => !!x && (typeof x.find === "string" || typeof x.image === "string");
const action = (a) => {
	const node = a;
	if (!node || typeof node !== "object") return;
	if (node.k === "Comp" && node.name === "Open") {
		const m = node.mappedProps ?? {};
		opens.push({
			title: literal(m.title ?? node.args?.[0]),
			what: literal(m.what ?? node.args?.[1]),
			context: literal(m.context ?? node.args?.[2]) ?? void 0
		});
	} else if (node.k === "Comp" && node.name === "Action") (node.args ?? []).forEach((x) => x.k === "Arr" ? (x.els ?? []).forEach(action) : action(x));
};
const STARTS_WITH_NUMBER = /^[~≈<>±€$£\s]*[-−+]?\d/;
const walk = (node) => {
	if (Array.isArray(node)) return node.forEach(walk);
	if (!node || typeof node !== "object") return;
	const n = node;
	if (n.type === "element" && n.typeName === "Sandbox") sandboxes.push({
		html: n.props?.html ?? "",
		tools: n.props?.tools ?? []
	});
	if (n.type === "element") {
		const p = n.props ?? {};
		action(p.action);
		if (n.typeName === "Row" && pictured(p) || n.typeName === "Photo") openable++;
		if (n.typeName === "Carousel" && Array.isArray(p.items) && p.variant !== "steps") for (const item of p.items) {
			if (pictured(item)) openable++;
			action(item?.action);
		}
	}
	if (n.type === "element" && n.typeName === "Compare" && Array.isArray(n.props?.rows)) for (const r of n.props.rows) {
		const values = Array.isArray(r?.values) ? r.values.map(String) : [];
		if (values.length > 1 && values.every((v) => STARTS_WITH_NUMBER.test(v)) && !compareRow({
			...r,
			values
		})) unbarred.push(String(r.label ?? ""));
	}
	Object.values(n.props ?? {}).forEach(walk);
};
walk(parsed.root);
const { meta } = parsed;
console.log(JSON.stringify({
	errors: meta.errors.map((e) => ({
		code: e.code,
		component: e.component,
		message: e.message,
		path: e.path,
		statement: e.statementId,
		...e.severity ? { severity: e.severity } : {}
	})),
	unresolved: meta.unresolved,
	sandboxes,
	unbarred,
	opens,
	openable,
	tree: parsed.root ?? null,
	state: parsed.stateDeclarations ?? {}
}));
//#endregion
export {};
