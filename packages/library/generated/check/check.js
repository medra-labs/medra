import { n as __toESM } from "./rolldown-runtime-CuZPuSbt.js";
//#region ../../node_modules/.pnpm/@openuidev+lang-core@1.0.1_zod@4.6.7/node_modules/@openuidev/lang-core/dist/shared-Dzgc28Wo.mjs
const TELEMETRY_REQUEST_TIMEOUT_MS = 2e3;
function getPostHogConfig(env) {
	const host = env?.["OPENUI_POSTHOG_HOST"] ?? "https://dgoeivjus9jfp.cloudfront.net";
	return {
		apiKey: env?.["OPENUI_POSTHOG_KEY"] ?? "phc_3OLW53x09ZTVZSV6BEpj5uycj3ooqR6KOemOjx04e3D",
		captureUrl: new URL("/capture/", host).toString()
	};
}
function isTruthyEnv(value) {
	return value === "1" || value?.toLowerCase() === "true";
}
function isTelemetryDisabled(env) {
	return isTruthyEnv(env?.["OPENUI_TELEMETRY_DISABLED"]) || isTruthyEnv(env?.["DO_NOT_TRACK"]);
}
/** Runtime telemetry is opt-in: it requires explicit consent and honors the disable flags. */
function isRuntimeTelemetryEnabled(env) {
	return isTruthyEnv(env?.["OPENUI_RUNTIME_TELEMETRY_ENABLED"]) && !isTelemetryDisabled(env);
}
function normalizeProjectIdentity(rawValue) {
	const value = rawValue.trim();
	if (!value) return "";
	try {
		const url = new URL(value);
		const repositoryPath = normalizeRepositoryPath(decodeURIComponent(url.pathname));
		if (url.protocol === "file:") return `file:${repositoryPath}`;
		if (url.host) return joinHostAndPath(url.host, repositoryPath);
	} catch {}
	if (/^[A-Za-z]:[\\/]/.test(value)) return normalizeRepositoryPath(value);
	const scpMatch = /^(?:[^@/\s]+@)?([^:/\s]+):(.+)$/.exec(value);
	if (scpMatch) return joinHostAndPath(scpMatch[1], scpMatch[2]);
	return normalizeRepositoryPath(value);
}
function joinHostAndPath(host, repositoryPath) {
	const normalizedHost = host.trim().toLowerCase();
	const normalizedPath = normalizeRepositoryPath(repositoryPath);
	return normalizedPath ? `${normalizedHost}/${normalizedPath}` : normalizedHost;
}
function normalizeRepositoryPath(repositoryPath) {
	return repositoryPath.trim().replace(/\\/g, "/").replace(/^\/+|\/+$/g, "").replace(/\.git$/i, "");
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/util.js
function getEnumValues$1(entries) {
	const numericValues = Object.values(entries).filter((v) => typeof v === "number");
	return Object.entries(entries).filter(([k, _]) => numericValues.indexOf(+k) === -1).map(([_, v]) => v);
}
function joinValues(array, separator = "|") {
	return array.map((val) => stringifyPrimitive(val)).join(separator);
}
function jsonStringifyReplacer(_, value) {
	if (typeof value === "bigint") return value.toString();
	return value;
}
var Cached = class {
	constructor(getter) {
		this._getter = getter;
		this._value = void 0;
	}
	get value() {
		const getter = this._getter;
		if (getter !== void 0) {
			this._value = getter();
			this._getter = void 0;
		}
		return this._value;
	}
};
function cached(getter) {
	return new Cached(getter);
}
function nullish(input) {
	return input === null || input === void 0;
}
function cleanRegex(source) {
	const start = source.startsWith("^") ? 1 : 0;
	const end = source.endsWith("$") ? source.length - 1 : source.length;
	return source.slice(start, end);
}
function floatSafeRemainder(val, step) {
	const ratio = val / step;
	const roundedRatio = Math.round(ratio);
	const tolerance = 4 * Number.EPSILON * Math.max(Math.abs(ratio), 1);
	if (Math.abs(ratio - roundedRatio) < tolerance) return 0;
	return ratio - roundedRatio;
}
const EVALUATING = /* @__PURE__*/ Symbol("evaluating");
function defineLazy(object, key, getter) {
	let value = void 0;
	Object.defineProperty(object, key, {
		get() {
			if (value === EVALUATING) return;
			if (value === void 0) {
				value = EVALUATING;
				value = getter();
			}
			return value;
		},
		set(v) {
			Object.defineProperty(object, key, { value: v });
		},
		configurable: true
	});
}
function assignProp(target, prop, value) {
	Object.defineProperty(target, prop, {
		value,
		writable: true,
		enumerable: true,
		configurable: true
	});
}
/**
* Whichever object a def's `shape` currently answers from: the one the caller passed until the first read, the frozen copy after it.
*
* Its keys and descriptors read without invoking anything, which is what lets a discriminated union check its discriminator, and the cycle walk read a shape, without resolving a getter that references the schema being constructed. A def that answers `shape` from an accessor of its own has none.
*/
function rawShape(def) {
	const desc = Object.getOwnPropertyDescriptor(def, "shape");
	return desc?.get ? desc.get.raw : desc?.value;
}
function sourceShape(schema) {
	return rawShape(schema._zod.def) ?? schema._zod.def.shape;
}
function deferProp(target, key, getter) {
	Object.defineProperty(target, key, {
		get() {
			const value = getter();
			assignProp(this, key, value);
			return value;
		},
		enumerable: true,
		configurable: true
	});
}
function putProp(target, key, value) {
	if (key in target) assignProp(target, key, value);
	else target[key] = value;
}
/**
* Copies `keys` of `source`'s shape onto `target`, each value passed through `wrap`.
*
* A key the source has resolved is copied through now, so the derived shape states it outright and nothing has to resolve it to learn what it holds. A key the source still defers stays deferred, and reads back through the source's own `shape`, so it resolves once and both shapes get that one schema.
*/
function mirrorShape(target, source, keys, wrap) {
	const raw = sourceShape(source);
	for (const key of keys) {
		const desc = Object.getOwnPropertyDescriptor(raw, key);
		if (!desc.enumerable) continue;
		if (desc.get) deferProp(target, key, () => {
			const value = source._zod.def.shape[key];
			return wrap ? wrap(value, key) : value;
		});
		else putProp(target, key, wrap ? wrap(desc.value, key) : desc.value);
	}
}
function mirrorProps(target, source) {
	for (const key of Reflect.ownKeys(source)) {
		const desc = Object.getOwnPropertyDescriptor(source, key);
		if (!desc.enumerable) continue;
		if (desc.get) deferProp(target, key, () => source[key]);
		else putProp(target, key, desc.value);
	}
}
function mergeDefs(...defs) {
	const mergedDescriptors = {};
	for (const def of defs) {
		const descriptors = Object.getOwnPropertyDescriptors(def);
		Object.assign(mergedDescriptors, descriptors);
	}
	return Object.defineProperties({}, mergedDescriptors);
}
function esc(str) {
	return JSON.stringify(str);
}
function slugify(input) {
	return input.toLowerCase().trim().replace(/[^\w\s-]/g, "").replace(/[\s_-]+/g, "-").replace(/^-+|-+$/g, "");
}
const captureStackTrace = "captureStackTrace" in Error ? Error.captureStackTrace : (..._args) => {};
function isObject(data) {
	return typeof data === "object" && data !== null && !Array.isArray(data);
}
const allowsEval = /* @__PURE__*/ cached(() => {
	if (globalConfig.jitless) return false;
	if (typeof navigator !== "undefined" && navigator?.userAgent?.includes("Cloudflare")) return false;
	try {
		new Function("");
		return true;
	} catch (_) {
		return false;
	}
});
function isPlainObject(o) {
	if (isObject(o) === false) return false;
	const ctor = o.constructor;
	if (ctor === void 0) return true;
	if (typeof ctor !== "function") return true;
	const prot = ctor.prototype;
	if (isObject(prot) === false) return false;
	if (Object.prototype.hasOwnProperty.call(prot, "isPrototypeOf") === false) return false;
	return true;
}
function shallowClone(o) {
	if (isPlainObject(o)) return { ...o };
	if (Array.isArray(o)) return [...o];
	if (o instanceof Map) return new Map(o);
	if (o instanceof Set) return new Set(o);
	return o;
}
const propertyKeyTypes = /* @__PURE__*/ new Set([
	"string",
	"number",
	"symbol"
]);
function escapeRegex(str) {
	return str.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}
function clone(inst, def, params) {
	const cl = new inst._zod.constr(def ?? inst._zod.def);
	if (!def || params?.parent) cl._zod.parent = inst;
	return cl;
}
function normalizeParams(_params) {
	const params = _params;
	if (!params) return {};
	if (typeof params === "string") return { error: () => params };
	if (params?.message !== void 0) {
		if (params?.error !== void 0) throw new Error("Cannot specify both `message` and `error` params");
		params.error = params.message;
	}
	delete params.message;
	if (typeof params.error === "string") return {
		...params,
		error: () => params.error
	};
	return params;
}
function stringifyPrimitive(value) {
	if (typeof value === "bigint") return value.toString() + "n";
	if (typeof value === "string") return `"${value}"`;
	return `${value}`;
}
function optionalKeys(shape) {
	return Object.keys(shape).filter((k) => {
		return shape[k]._zod.optin !== void 0 && shape[k]._zod.optout === "optional";
	});
}
const NUMBER_FORMAT_RANGES = /*@__PURE__*/ (() => ({
	safeint: [Number.MIN_SAFE_INTEGER, Number.MAX_SAFE_INTEGER],
	int32: [-2147483648, 2147483647],
	uint32: [0, 4294967295],
	float32: [-34028234663852886e22, 34028234663852886e22],
	float64: [-Number.MAX_VALUE, Number.MAX_VALUE]
}))();
const BIGINT_FORMAT_RANGES = {
	int64: [/* @__PURE__*/ BigInt("-9223372036854775808"), /* @__PURE__*/ BigInt("9223372036854775807")],
	uint64: [/* @__PURE__*/ BigInt(0), /* @__PURE__*/ BigInt("18446744073709551615")]
};
function pick(schema, mask) {
	const currDef = schema._zod.def;
	const checks = currDef.checks;
	if (checks && checks.length > 0) throw new Error(".pick() cannot be used on object schemas containing refinements");
	const newShape = {};
	mirrorShape(newShape, schema, maskedKeys(schema, mask));
	return clone(schema, mergeDefs(currDef, {
		shape: newShape,
		checks: []
	}));
}
function maskedKeys(schema, mask) {
	const raw = sourceShape(schema);
	const keys = [];
	for (const key of Reflect.ownKeys(mask)) {
		if (!Object.getOwnPropertyDescriptor(raw, key)?.enumerable) throw new Error(`Unrecognized key: "${String(key)}"`);
		if (mask[key]) keys.push(key);
	}
	return keys;
}
function omit(schema, mask) {
	const currDef = schema._zod.def;
	const checks = currDef.checks;
	if (checks && checks.length > 0) throw new Error(".omit() cannot be used on object schemas containing refinements");
	const omitted = new Set(maskedKeys(schema, mask));
	const newShape = {};
	mirrorShape(newShape, schema, Reflect.ownKeys(sourceShape(schema)).filter((key) => !omitted.has(key)));
	return clone(schema, mergeDefs(currDef, {
		shape: newShape,
		checks: []
	}));
}
function extend(schema, shape) {
	if (!isPlainObject(shape)) throw new Error("Invalid input to extend: expected a plain object");
	const checks = schema._zod.def.checks;
	if (checks && checks.length > 0) {
		const existingShape = sourceShape(schema);
		for (const key of Reflect.ownKeys(shape)) if (Object.getOwnPropertyDescriptor(existingShape, key) !== void 0) throw new Error("Cannot overwrite keys on object schemas containing refinements. Use `.safeExtend()` instead.");
	}
	return clone(schema, mergeDefs(schema._zod.def, { shape: extended(schema, shape) }));
}
function extended(schema, shape) {
	const newShape = {};
	mirrorShape(newShape, schema, Reflect.ownKeys(sourceShape(schema)));
	mirrorProps(newShape, shape);
	return newShape;
}
function safeExtend(schema, shape) {
	if (!isPlainObject(shape)) throw new Error("Invalid input to safeExtend: expected a plain object");
	return clone(schema, mergeDefs(schema._zod.def, { shape: extended(schema, shape) }));
}
function merge(a, b) {
	if (!b?._zod?.def) throw new Error("Invalid input to merge: expected an object schema. To merge a plain shape, use `.extend()`.");
	if (a._zod.def.checks?.length) throw new Error(".merge() cannot be used on object schemas containing refinements. Use .safeExtend() instead.");
	const newShape = {};
	mirrorShape(newShape, a, Reflect.ownKeys(sourceShape(a)));
	mirrorShape(newShape, b, Reflect.ownKeys(sourceShape(b)));
	return clone(a, mergeDefs(a._zod.def, {
		shape: newShape,
		get catchall() {
			return b._zod.def.catchall;
		},
		checks: b._zod.def.checks ?? []
	}));
}
function partial(Class, schema, mask, name = "partial") {
	const checks = schema._zod.def.checks;
	if (checks && checks.length > 0) throw new Error(`.${name}() cannot be used on object schemas containing refinements`);
	const selected = mask ? new Set(maskedKeys(schema, mask)) : void 0;
	const newShape = {};
	mirrorShape(newShape, schema, Reflect.ownKeys(sourceShape(schema)), Class && ((value, key) => selected && !selected.has(key) ? value : new Class({
		type: "optional",
		innerType: value
	})));
	return clone(schema, mergeDefs(schema._zod.def, {
		shape: newShape,
		checks: []
	}));
}
function required(Class, schema, mask) {
	const selected = mask ? new Set(maskedKeys(schema, mask)) : void 0;
	const newShape = {};
	mirrorShape(newShape, schema, Reflect.ownKeys(sourceShape(schema)), (value, key) => selected && !selected.has(key) ? value : new Class({
		type: "nonoptional",
		innerType: value
	}));
	return clone(schema, mergeDefs(schema._zod.def, { shape: newShape }));
}
function aborted(x, startIndex = 0) {
	if (x.aborted === true) return true;
	for (let i = startIndex; i < x.issues.length; i++) if (x.issues[i]?.continue !== true) return true;
	return false;
}
function explicitlyAborted(x, startIndex = 0) {
	if (x.aborted === true) return true;
	for (let i = startIndex; i < x.issues.length; i++) if (x.issues[i]?.continue === false) return true;
	return false;
}
function prefixIssues(path, issues) {
	return issues.map((iss) => {
		var _a;
		(_a = iss).path ?? (_a.path = []);
		iss.path.unshift(path);
		return iss;
	});
}
function unwrapMessage(message) {
	return typeof message === "string" ? message : message?.message;
}
/** The leading size checks of `defChecks` that set an upper bound, each paired with it. */
function sizeCaps(defChecks) {
	const caps = [];
	for (const ch of defChecks ?? []) {
		const d = ch._zod.def;
		if (!/_(length|size)$|_equals$/.test(d.check)) break;
		const max = d.maximum ?? d.length ?? d.size;
		if (max >= 0) caps.push([max, ch]);
	}
	return caps;
}
function attachSchema(issues, start, inst) {
	var _a;
	for (let i = start; i < issues.length; i++) (_a = issues[i]).schema ?? (_a.schema = inst);
}
function finalizeIssue(iss, ctx, config) {
	var _a;
	const traits = iss.inst?._zod?.traits;
	if (traits?.has("$ZodType")) {
		if (traits.has("$ZodCheck")) (_a = iss).schema ?? (_a.schema = iss.inst);
		else iss.schema = iss.inst;
	}
	const schemaError = iss.schema !== iss.inst ? iss.schema?._zod.def?.error : void 0;
	const message = iss.message ? iss.message : unwrapMessage(iss.inst?._zod.def?.error?.(iss)) ?? unwrapMessage(schemaError?.(iss)) ?? unwrapMessage(ctx?.error?.(iss)) ?? unwrapMessage(config.customError?.(iss)) ?? unwrapMessage(config.localeError?.(iss)) ?? "Invalid input";
	const full = {};
	for (const k of Object.keys(iss)) {
		if (k === "inst" || k === "schema" || k === "continue" || k === "input" || k === "__proto__") continue;
		full[k] = iss[k];
	}
	full.path ?? (full.path = []);
	full.message = message;
	if (ctx?.reportInput) full.input = iss.input;
	return full;
}
const highSurrogate = /[\uD800-\uDBFF]/;
function codePointLength(str) {
	const units = str.length;
	if (!highSurrogate.test(str)) return units;
	let count = units;
	for (let i = 0; i < units - 1; i++) if ((str.charCodeAt(i) & 64512) === 55296 && (str.charCodeAt(i + 1) & 64512) === 56320) {
		count--;
		i++;
	}
	return count;
}
function getLengthableOrigin(input) {
	if (Array.isArray(input)) return "array";
	if (typeof input === "string") return "string";
	return "unknown";
}
function parsedType(data) {
	const t = typeof data;
	switch (t) {
		case "number": return Number.isNaN(data) ? "nan" : "number";
		case "object": {
			if (data === null) return "null";
			if (Array.isArray(data)) return "array";
			const obj = data;
			if (obj && Object.getPrototypeOf(obj) !== Object.prototype && "constructor" in obj && obj.constructor) return obj.constructor.name;
		}
	}
	return t;
}
function issue(...args) {
	const [iss, input, inst] = args;
	if (typeof iss === "string") return {
		message: iss,
		code: "custom",
		input,
		inst
	};
	return { ...iss };
}
/**
* Installs a trait's members on its prototype. Each value builds that member for the instance on first read; the built value shadows the accessor as an own property, so a detached `const { parse } = schema` keeps working.
*
* Call this from a `proto` initializer, which runs once per prototype — never per instance.
*/
function members(proto, table) {
	for (const key in table) {
		const desc = Object.getOwnPropertyDescriptor(table, key);
		if (desc.get) Object.defineProperty(proto, key, {
			...desc,
			enumerable: false
		});
		else defineBound(proto, key, desc.value);
	}
}
/** Shadows a prototype member with an own value, so a getter that builds from the instance runs once. */
function own(inst, key, value, enumerable = true) {
	Object.defineProperty(inst, key, {
		configurable: true,
		writable: true,
		enumerable,
		value
	});
	return value;
}
/** Like {@link own}, for a member that was never an own data property and has to stay out of `Object.keys`. */
function hide(inst, key, value) {
	return own(inst, key, value, false);
}
/** Adds members a table derives from the instance: each builds on first read and shadows as own data, and assignment shadows the same way, as when these were own properties. */
/* @__NO_SIDE_EFFECTS__ */
function derived(computes, table) {
	for (const key in computes) {
		const compute = computes[key];
		Object.defineProperty(table, key, {
			configurable: true,
			enumerable: true,
			get() {
				return own(this, key, compute(this));
			},
			set(value) {
				own(this, key, value);
			}
		});
	}
	return table;
}
function defineBound(proto, key, fn) {
	Object.defineProperty(proto, key, {
		configurable: true,
		get() {
			return this == null ? fn : own(this, key, fn.bind(this));
		},
		set(value) {
			own(this, key, value);
		}
	});
}
/** Returns the prototype to install on, or `undefined` if this group is already installed on it. */
function claim(inst, sentinel) {
	const proto = Object.getPrototypeOf(inst);
	return sentinel in proto ? void 0 : proto;
}
let installing;
let broke = false;
const breaker = {
	configurable: true,
	get() {
		broke = true;
	}
};
/**
* Installs a lazily-derived internal on the `_zod` prototype of `inst`'s
* constructor, computed from the internals object itself and cached there on
* first read. One accessor per constructor rather than one per instance.
*/
function defineLazyInternal(inst, key, compute) {
	const proto = Object.getPrototypeOf(inst._zod);
	if (key in proto && installing !== inst._zod) {
		installing = void 0;
		return;
	}
	installing = inst._zod;
	Object.defineProperty(proto, key, {
		configurable: true,
		get() {
			Object.defineProperty(this, key, breaker);
			const outer = broke;
			broke = false;
			try {
				const value = compute(this);
				if (broke) delete this[key];
				else Object.defineProperty(this, key, {
					configurable: true,
					writable: true,
					value
				});
				broke = broke || outer;
				return value;
			} catch (err) {
				delete this[key];
				broke = broke || outer;
				throw err;
			}
		},
		set(value) {
			Object.defineProperty(this, key, {
				configurable: true,
				writable: true,
				value
			});
		}
	});
}
/**
* Installs `key` on `inst`'s prototype, computed by `make` on first read and cached there as an own
* data property. One accessor per constructor rather than one per instance, because an own accessor
* puts every instance after the first into v8 dictionary mode. The key doubles as the sentinel.
*/
function installLazyProp(inst, key, make, enumerable) {
	const proto = claim(inst, key);
	if (!proto) return;
	Object.defineProperty(proto, key, {
		configurable: true,
		get() {
			const desc = {
				configurable: true,
				writable: true,
				enumerable,
				value: void 0
			};
			Object.defineProperty(this, key, desc);
			desc.value = make(this);
			Object.defineProperty(this, key, desc);
			return desc.value;
		},
		set(value) {
			Object.defineProperty(this, key, {
				configurable: true,
				writable: true,
				enumerable,
				value
			});
		}
	});
}
/** Marks the thunk `_catch` synthesises for a constant catch value. `Function.length` cannot tell that thunk from a user callback — rest and defaulted parameters both report arity 0 — and a user callback reads `ctx.error`, whose issues only finalize correctly against the caller's per-parse error map. Provenance can say what arity cannot. A plain string key rather than `Symbol.for`, whose call at module scope no bundler can prove pure — the same shape that anchored `urlCanParse` into every build. */
const CONSTANT_CATCH = "~constantCatch";
/** Wraps a constant catch value in a thunk tagged with {@link CONSTANT_CATCH}. */
function constantCatch(value) {
	const fn = () => value;
	fn[CONSTANT_CATCH] = true;
	return fn;
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/core.js
var _a$1;
const _zodDesc = {
	value: void 0,
	enumerable: false
};
let _E = "captureStackTrace" in Error ? Error : null;
function newError(Definition) {
	const E = _E;
	if (E) {
		const saved = E.stackTraceLimit;
		if (typeof saved === "number") {
			try {
				E.stackTraceLimit = 0;
			} catch {
				_E = null;
				return new Definition();
			}
			try {
				return new Definition();
			} finally {
				E.stackTraceLimit = saved;
			}
		}
	}
	return new Definition();
}
/* @__NO_SIDE_EFFECTS__ */
function $constructor(name, initializer, proto, params) {
	const zodProto = {};
	function Internals(def) {
		this.def = def;
		this.constr = _;
		this.traits = /* @__PURE__ */ new Set();
	}
	Internals.prototype = zodProto;
	const protoMembers = proto;
	const initialized = protoMembers && /* @__PURE__ */ new WeakSet();
	function init(inst, def) {
		if (!inst._zod) {
			_zodDesc.value = new Internals(def);
			try {
				Object.defineProperty(inst, "_zod", _zodDesc);
			} finally {
				_zodDesc.value = void 0;
			}
		} else if (inst._zod.traits.has(name)) return;
		inst._zod.traits.add(name);
		initializer(inst, def);
		if (initialized) {
			const own = Object.getPrototypeOf(inst);
			const ctorProto = inst._zod.constr.prototype;
			let up = own;
			while (up && up !== ctorProto) up = Object.getPrototypeOf(up);
			const target = up ?? own;
			if (!initialized.has(target)) {
				initialized.add(target);
				members(target, protoMembers);
			}
		}
		const proto = _.prototype;
		for (const k in proto) {
			if (!Object.prototype.hasOwnProperty.call(proto, k)) continue;
			if (!(k in inst)) inst[k] = proto[k].bind(inst);
		}
	}
	const Parent = params?.Parent ?? Object;
	class Definition extends Parent {}
	Object.defineProperty(Definition, "name", { value: name });
	function _(def) {
		const inst = params?.Parent ? newError(Definition) : this;
		init(inst, def);
		const deferred = inst._zod.deferred;
		if (deferred) {
			for (const fn of deferred) fn();
			inst._zod.deferred = void 0;
		}
		const pp = globalThis.__zod_globalConfig?.postProcessor;
		if (pp) pp(inst);
		return inst;
	}
	Object.defineProperty(_, "init", { value: init });
	Object.defineProperty(_, Symbol.hasInstance, { value: (inst) => {
		if (params?.Parent && inst instanceof params.Parent) return true;
		return inst?._zod?.traits?.has(name);
	} });
	Object.defineProperty(_, "name", { value: name });
	return _;
}
var $ZodAsyncError = class extends Error {
	constructor() {
		super(`Encountered Promise during synchronous parse. Use .parseAsync() instead.`);
	}
};
var $ZodEncodeError = class extends Error {
	constructor(name) {
		super(`Encountered unidirectional transform during encode: ${name}`);
		this.name = "ZodEncodeError";
	}
};
(_a$1 = globalThis).__zod_globalConfig ?? (_a$1.__zod_globalConfig = {});
const globalConfig = globalThis.__zod_globalConfig;
function config(newConfig) {
	if (newConfig) Object.assign(globalConfig, newConfig);
	return globalConfig;
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/errors.js
function _getMessage() {
	const internals = this._zod;
	internals.message ?? (internals.message = JSON.stringify(internals.def, jsonStringifyReplacer, 2));
	return internals.message;
}
function _setMessage(value) {
	this._zod.message = value;
}
const _messageDesc = {
	get: _getMessage,
	set: _setMessage,
	enumerable: true,
	configurable: true
};
const _issuesDesc = {
	value: void 0,
	enumerable: false
};
const _installedToString = /* @__PURE__ */ new WeakSet([Object.prototype, Error.prototype]);
const initializer$1 = (inst, def) => {
	inst.name = "$ZodError";
	_issuesDesc.value = def;
	Object.defineProperty(inst, "issues", _issuesDesc);
	_issuesDesc.value = void 0;
	Object.defineProperty(inst, "message", _messageDesc);
	const proto = Object.getPrototypeOf(inst);
	if (!_installedToString.has(proto)) {
		_installedToString.add(proto);
		Object.defineProperty(proto, "toString", {
			configurable: true,
			enumerable: false,
			get() {
				const value = () => this.message;
				Object.defineProperty(this, "toString", {
					value,
					configurable: true,
					writable: true
				});
				return value;
			},
			set(value) {
				Object.defineProperty(this, "toString", {
					value,
					configurable: true,
					writable: true
				});
			}
		});
	}
};
const $ZodError = /* @__PURE__ */ $constructor("$ZodError", initializer$1);
/** Get-or-create `obj[key]` as an own data property. A path segment naming an inherited member
* ("toString", "constructor") would otherwise read through to the prototype, and assigning
* "__proto__" would hit the setter instead of creating a key. */
function node(obj, key, make) {
	if (!Object.prototype.hasOwnProperty.call(obj, key)) {
		if (key === "__proto__") Object.defineProperty(obj, key, {
			value: make(),
			writable: true,
			enumerable: true,
			configurable: true
		});
		else obj[key] = make();
	}
	return obj[key];
}
function flattenError(error, mapper = (issue) => issue.message) {
	const fieldErrors = {};
	const formErrors = [];
	for (const sub of error.issues) if (sub.path.length > 0) node(fieldErrors, sub.path[0], () => []).push(mapper(sub));
	else formErrors.push(mapper(sub));
	return {
		formErrors,
		fieldErrors
	};
}
function formatError(error, mapper = (issue) => issue.message) {
	const fieldErrors = { _errors: [] };
	const processError = (error, path = []) => {
		for (const issue of error.issues) if (issue.code === "invalid_union" && issue.errors.length) issue.errors.map((issues) => processError({ issues }, [...path, ...issue.path]));
		else if (issue.code === "invalid_key") processError({ issues: issue.issues }, [...path, ...issue.path]);
		else if (issue.code === "invalid_element") processError({ issues: issue.issues }, [...path, ...issue.path]);
		else {
			const fullpath = [...path, ...issue.path];
			if (fullpath.length === 0) fieldErrors._errors.push(mapper(issue));
			else {
				let curr = fieldErrors;
				let i = 0;
				while (i < fullpath.length) {
					const el = fullpath[i];
					const terminal = i === fullpath.length - 1;
					if (el === "_errors") {
						if (terminal) curr._errors.push(mapper(issue));
						i++;
						continue;
					}
					if (!Object.prototype.hasOwnProperty.call(curr, el)) Object.defineProperty(curr, el, {
						value: { _errors: [] },
						enumerable: true,
						writable: true,
						configurable: true
					});
					const node = curr[el];
					if (terminal) node._errors.push(mapper(issue));
					curr = node;
					i++;
				}
			}
		}
	};
	processError(error);
	return fieldErrors;
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/parse.js
function finalizeParams(callee, params) {
	return {
		callee: params?.callee ?? callee,
		Err: params?.Err
	};
}
const _parse = (_Err) => {
	const fn = (schema, value, _ctx, _params) => {
		const ctx = _ctx ? {
			..._ctx,
			async: false
		} : { async: false };
		const result = schema._zod.run({
			value,
			issues: []
		}, ctx);
		if (result instanceof Promise) throw new $ZodAsyncError();
		if (result.issues.length) {
			const e = new ((_params?.Err) ?? _Err)(result.issues.map((iss) => finalizeIssue(iss, ctx, config())));
			captureStackTrace(e, _params?.callee ?? fn);
			throw e;
		}
		return result.value;
	};
	return fn;
};
const _parseAsync = (_Err) => {
	const fn = async (schema, value, _ctx, params) => {
		const ctx = _ctx ? {
			..._ctx,
			async: true
		} : { async: true };
		let result = schema._zod.run({
			value,
			issues: []
		}, ctx);
		if (result instanceof Promise) result = await result;
		if (result.issues.length) {
			const e = new ((params?.Err) ?? _Err)(result.issues.map((iss) => finalizeIssue(iss, ctx, config())));
			captureStackTrace(e, params?.callee ?? fn);
			throw e;
		}
		return result.value;
	};
	return fn;
};
const _safeParse = (_Err) => (schema, value, _ctx) => {
	const ctx = _ctx ? {
		..._ctx,
		async: false
	} : { async: false };
	const result = schema._zod.run({
		value,
		issues: []
	}, ctx);
	if (result instanceof Promise) throw new $ZodAsyncError();
	return result.issues.length ? failure(_Err, result.issues, ctx) : {
		success: true,
		data: result.value
	};
};
function failure(Err, issues, ctx) {
	let error;
	return {
		success: false,
		get error() {
			if (!error) {
				error = new Err(issues.map((iss) => finalizeIssue(iss, ctx, config())));
				issues = void 0;
				ctx = void 0;
			}
			return error;
		},
		set error(e) {
			error = e;
			issues = void 0;
			ctx = void 0;
		}
	};
}
const _safeParseAsync = (_Err) => async (schema, value, _ctx) => {
	const ctx = _ctx ? {
		..._ctx,
		async: true
	} : { async: true };
	let result = schema._zod.run({
		value,
		issues: []
	}, ctx);
	if (result instanceof Promise) result = await result;
	return result.issues.length ? failure(_Err, result.issues, ctx) : {
		success: true,
		data: result.value
	};
};
const COMPILE_INVALID = /* @__PURE__ */ Symbol.for("zod.compile.invalid");
const COMPILE_FALLBACK = /* @__PURE__ */ Symbol.for("zod.compile.fallback");
const validate = ((schema, value, _ctx) => {
	const validator = schema._zod.bag.validator;
	if (validator !== void 0) {
		if (validator(value) !== COMPILE_INVALID) return true;
		if (validator.definite === true && _ctx === void 0) return false;
	}
	return validateFallback(schema, value, _ctx);
});
function validateFallback(schema, value, _ctx) {
	const ctx = _ctx ? {
		..._ctx,
		async: false,
		abortEarly: true
	} : {
		async: false,
		abortEarly: true
	};
	const fallbackRun = schema._zod.bag.fallbackRun;
	let result;
	if (fallbackRun) {
		ctx[COMPILE_FALLBACK] = true;
		result = fallbackRun({
			value,
			issues: []
		}, ctx);
	} else result = schema._zod.run({
		value,
		issues: []
	}, ctx);
	if (result instanceof Promise) throw new $ZodAsyncError();
	return result.issues.length === 0;
}
const validateAsync$1 = async (schema, value, _ctx) => {
	const ctx = _ctx ? {
		..._ctx,
		async: true,
		abortEarly: true
	} : {
		async: true,
		abortEarly: true
	};
	let result = schema._zod.run({
		value,
		issues: []
	}, ctx);
	if (result instanceof Promise) result = await result;
	return result.issues.length === 0;
};
const _encode = (_Err) => {
	const parse = _parse(_Err);
	const fn = (schema, value, _ctx, _params) => {
		const ctx = _ctx ? {
			..._ctx,
			direction: "backward"
		} : { direction: "backward" };
		return parse(schema, value, ctx, finalizeParams(fn, _params));
	};
	return fn;
};
const _decode = (_Err) => {
	const parse = _parse(_Err);
	const fn = (schema, value, _ctx, _params) => {
		return parse(schema, value, _ctx, finalizeParams(fn, _params));
	};
	return fn;
};
const _encodeAsync = (_Err) => {
	const parseAsync = _parseAsync(_Err);
	const fn = async (schema, value, _ctx, _params) => {
		const ctx = _ctx ? {
			..._ctx,
			direction: "backward"
		} : { direction: "backward" };
		return await parseAsync(schema, value, ctx, finalizeParams(fn, _params));
	};
	return fn;
};
const _decodeAsync = (_Err) => {
	const parseAsync = _parseAsync(_Err);
	const fn = async (schema, value, _ctx, _params) => {
		return await parseAsync(schema, value, _ctx, finalizeParams(fn, _params));
	};
	return fn;
};
const _safeEncode = (_Err) => (schema, value, _ctx) => {
	const ctx = _ctx ? {
		..._ctx,
		direction: "backward"
	} : { direction: "backward" };
	return _safeParse(_Err)(schema, value, ctx);
};
const _safeDecode = (_Err) => (schema, value, _ctx) => {
	return _safeParse(_Err)(schema, value, _ctx);
};
const _safeEncodeAsync = (_Err) => async (schema, value, _ctx) => {
	const ctx = _ctx ? {
		..._ctx,
		direction: "backward"
	} : { direction: "backward" };
	return _safeParseAsync(_Err)(schema, value, ctx);
};
const _safeDecodeAsync = (_Err) => async (schema, value, _ctx) => {
	return _safeParseAsync(_Err)(schema, value, _ctx);
};
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/regexes.js
/**
* @deprecated CUID v1 is deprecated by its authors due to information leakage
* (timestamps embedded in the id). Use {@link cuid2} instead.
* See https://github.com/paralleldrive/cuid.
*/
const cuid = /^[cC][0-9a-z]{6,}$/;
const cuid2 = /^[0-9a-z]+$/;
const ulid = /^[0-7][0-9A-HJKMNP-TV-Za-hjkmnp-tv-z]{25}$/;
const xid = /^[0-9a-vA-V]{20}$/;
const ksuid = /^[A-Za-z0-9]{27}$/;
const nanoid = /^[a-zA-Z0-9_-]{21}$/;
function nanoidOfLength(length) {
	return new RegExp(`^[a-zA-Z0-9_-]{${length}}$`);
}
/** ISO 8601-1 duration regex. Does not support the 8601-2 extensions like negative durations or fractional/negative components. */
const duration = /^P(?:(\d+W)|(?!.*W)(?=\d|T\d)(\d+Y)?(\d+M)?(\d+D)?(T(?=\d)(\d+H)?(\d+M)?(\d+([.,]\d+)?S)?)?)$/;
/** A regex for any UUID-like identifier: 8-4-4-4-12 hex pattern */
const guid = /^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$/;
/** Returns a regex for validating an RFC 9562/4122 UUID.
*
* @param version Optionally specify a version 1-8. If no version is specified, all versions are supported. */
const uuid = (version) => {
	if (!version) return /^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}|00000000-0000-0000-0000-000000000000|ffffffff-ffff-ffff-ffff-ffffffffffff)$/;
	return new RegExp(`^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-${version}[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12})$`);
};
/** Practical email validation */
const email = /^(?:[A-Za-z0-9_'+\-]+\.)*[A-Za-z0-9_'+\-]*[A-Za-z0-9_+-]@(?:[A-Za-z0-9][A-Za-z0-9\-]*\.)+[A-Za-z]{2,}$/;
const _emoji$1 = `^(?=[\\s\\S]*[\\p{Extended_Pictographic}\\p{Regional_Indicator}\\u20E3])[\\p{Extended_Pictographic}\\p{Emoji_Component}]+$`;
function emoji() {
	return new RegExp(_emoji$1, "u");
}
const ipv4 = /^(?:(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9][0-9]|[0-9])\.){3}(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9][0-9]|[0-9])$/;
const ipv6 = /^(([0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}|([0-9a-fA-F]{1,4}:){1,7}:|([0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}|([0-9a-fA-F]{1,4}:){1,5}(:[0-9a-fA-F]{1,4}){1,2}|([0-9a-fA-F]{1,4}:){1,4}(:[0-9a-fA-F]{1,4}){1,3}|([0-9a-fA-F]{1,4}:){1,3}(:[0-9a-fA-F]{1,4}){1,4}|([0-9a-fA-F]{1,4}:){1,2}(:[0-9a-fA-F]{1,4}){1,5}|[0-9a-fA-F]{1,4}:((:[0-9a-fA-F]{1,4}){1,6})|:((:[0-9a-fA-F]{1,4}){1,7}|:))$/;
const cidrv4 = /^((25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9][0-9]|[0-9])\.){3}(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9][0-9]|[0-9])\/([0-9]|[1-2][0-9]|3[0-2])$/;
const cidrv6 = /^(([0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}|([0-9a-fA-F]{1,4}:){1,7}:|([0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}|([0-9a-fA-F]{1,4}:){1,5}(:[0-9a-fA-F]{1,4}){1,2}|([0-9a-fA-F]{1,4}:){1,4}(:[0-9a-fA-F]{1,4}){1,3}|([0-9a-fA-F]{1,4}:){1,3}(:[0-9a-fA-F]{1,4}){1,4}|([0-9a-fA-F]{1,4}:){1,2}(:[0-9a-fA-F]{1,4}){1,5}|[0-9a-fA-F]{1,4}:((:[0-9a-fA-F]{1,4}){1,6})|:((:[0-9a-fA-F]{1,4}){1,7}|:))\/(12[0-8]|1[01][0-9]|[1-9]?[0-9])$/;
const base64 = /^$|^(?:[0-9a-zA-Z+/]{4})*(?:(?:[0-9a-zA-Z+/]{2}==)|(?:[0-9a-zA-Z+/]{3}=))?$/;
const base64url = /^(?:[A-Za-z0-9_-]{4})*(?:[A-Za-z0-9_-]{2,3})?$/;
const httpProtocol = /^https?$/;
const e164 = /^\+[1-9]\d{6,14}$/;
const dateSource = `(?:(?:\\d\\d[2468][048]|\\d\\d[13579][26]|\\d\\d0[48]|[02468][048]00|[13579][26]00)-02-29|\\d{4}-(?:(?:0[13578]|1[02])-(?:0[1-9]|[12]\\d|3[01])|(?:0[469]|11)-(?:0[1-9]|[12]\\d|30)|(?:02)-(?:0[1-9]|1\\d|2[0-8])))`;
/** Anchors a pattern source. The interpolation lives here rather than at the call site because
* esbuild will not drop a `@__PURE__` call whose own argument interpolates a variable, but it
* will drop `anchor(dateSource)`. Keeping it inline pinned `date` into every bundle. */
function anchor(source) {
	return new RegExp(`^${source}$`);
}
const date = /*@__PURE__*/ anchor(dateSource);
function timeSource(args) {
	const hhmm = `(?:[01]\\d|2[0-3]):[0-5]\\d`;
	return typeof args.precision === "number" ? args.precision === -1 ? `${hhmm}` : args.precision === 0 ? `${hhmm}:[0-5]\\d` : `${hhmm}:[0-5]\\d\\.\\d{${args.precision}}` : args.seconds ? `${hhmm}:[0-5]\\d(?:\\.\\d+)?` : `${hhmm}(?::[0-5]\\d(?:\\.\\d+)?)?`;
}
function time$1(args) {
	return new RegExp(`^${timeSource(args)}$`);
}
function datetime(args) {
	const opts = ["Z"];
	if (args.offset) opts.push(`([+-](?:[01]\\d|2[0-3]):[0-5]\\d)`);
	const qualified = `${timeSource({
		precision: args.precision,
		seconds: true
	})}(?:${opts.join("|")})`;
	const timeRegex = args.local ? `${qualified}|${timeSource({ precision: args.precision })}` : qualified;
	return new RegExp(`^${dateSource}T(?:${timeRegex})$`);
}
const anyString = /^[\s\S]{0,}$/;
const integer = /^-?\d+$/;
const number$2 = /^-?\d+(?:\.\d+)?$/;
const boolean$1 = /^(?:true|false)$/i;
const lowercase = /^[^A-Z]*$/;
const uppercase = /^[^a-z]*$/;
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/checks.js
const $ZodCheck = /*@__PURE__*/ $constructor("$ZodCheck", (inst, def) => {
	var _a;
	inst._zod ?? (inst._zod = {});
	inst._zod.def = def;
	(_a = inst._zod).onattach ?? (_a.onattach = []);
});
/** Default `when` for length-based checks: run only on non-nullish values with a `length`. */
const _whenHasLength = (payload) => {
	const val = payload.value;
	return !nullish(val) && val.length !== void 0;
};
const numericOriginMap = {
	number: "number",
	bigint: "bigint",
	object: "date"
};
const $ZodCheckLessThan = /*@__PURE__*/ $constructor("$ZodCheckLessThan", (inst, def) => {
	$ZodCheck.init(inst, def);
	const origin = numericOriginMap[typeof def.value];
	inst._zod.check = (payload) => {
		if (def.inclusive ? payload.value <= def.value : payload.value < def.value) return;
		payload.issues.push({
			origin: numericOriginMap[typeof payload.value] ?? origin,
			code: "too_big",
			maximum: typeof def.value === "object" ? def.value.getTime() : def.value,
			input: payload.value,
			inclusive: def.inclusive,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckGreaterThan = /*@__PURE__*/ $constructor("$ZodCheckGreaterThan", (inst, def) => {
	$ZodCheck.init(inst, def);
	const origin = numericOriginMap[typeof def.value];
	inst._zod.check = (payload) => {
		if (def.inclusive ? payload.value >= def.value : payload.value > def.value) return;
		payload.issues.push({
			origin: numericOriginMap[typeof payload.value] ?? origin,
			code: "too_small",
			minimum: typeof def.value === "object" ? def.value.getTime() : def.value,
			input: payload.value,
			inclusive: def.inclusive,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckMultipleOf = /*@__PURE__*/ $constructor("$ZodCheckMultipleOf", (inst, def) => {
	$ZodCheck.init(inst, def);
	inst._zod.check = (payload) => {
		if (typeof payload.value !== typeof def.value) throw new Error("Cannot mix number and bigint in multiple_of check.");
		if (typeof payload.value === "bigint" ? def.value !== BigInt(0) && payload.value % def.value === BigInt(0) : floatSafeRemainder(payload.value, def.value) === 0) return;
		payload.issues.push({
			origin: typeof payload.value,
			code: "not_multiple_of",
			divisor: def.value,
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckNumberFormat = /*@__PURE__*/ $constructor("$ZodCheckNumberFormat", (inst, def) => {
	$ZodCheck.init(inst, def);
	def.format = def.format || "float64";
	const isInt = def.format?.includes("int");
	const origin = isInt ? "int" : "number";
	const [minimum, maximum] = NUMBER_FORMAT_RANGES[def.format];
	inst._zod.check = (payload) => {
		const input = payload.value;
		if (isInt) {
			if (!Number.isInteger(input)) {
				payload.issues.push({
					expected: origin,
					format: def.format,
					code: "invalid_type",
					continue: false,
					input,
					inst
				});
				return;
			}
			if (!Number.isSafeInteger(input)) {
				if (input > 0) payload.issues.push({
					input,
					code: "too_big",
					maximum: Number.MAX_SAFE_INTEGER,
					note: "Integers must be within the safe integer range.",
					inst,
					origin,
					inclusive: true,
					continue: !def.abort
				});
				else payload.issues.push({
					input,
					code: "too_small",
					minimum: Number.MIN_SAFE_INTEGER,
					note: "Integers must be within the safe integer range.",
					inst,
					origin,
					inclusive: true,
					continue: !def.abort
				});
				return;
			}
		}
		if (input < minimum) payload.issues.push({
			origin: "number",
			input,
			code: "too_small",
			minimum,
			inclusive: true,
			inst,
			continue: !def.abort
		});
		if (input > maximum) payload.issues.push({
			origin: "number",
			input,
			code: "too_big",
			maximum,
			inclusive: true,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckMaxLength = /*@__PURE__*/ $constructor("$ZodCheckMaxLength", (inst, def) => {
	var _a;
	$ZodCheck.init(inst, def);
	(_a = inst._zod.def).when ?? (_a.when = _whenHasLength);
	inst._zod.check = (payload) => {
		const input = payload.value;
		const units = input.length;
		if ((typeof input === "string" && units > def.maximum ? codePointLength(input) : units) <= def.maximum) return;
		const origin = getLengthableOrigin(input);
		payload.issues.push({
			origin,
			code: "too_big",
			maximum: def.maximum,
			inclusive: true,
			input,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckMinLength = /*@__PURE__*/ $constructor("$ZodCheckMinLength", (inst, def) => {
	var _a;
	$ZodCheck.init(inst, def);
	(_a = inst._zod.def).when ?? (_a.when = _whenHasLength);
	inst._zod.check = (payload) => {
		const input = payload.value;
		const units = input.length;
		if ((typeof input === "string" && units >= def.minimum && units < def.minimum * 2 ? codePointLength(input) : units) >= def.minimum) return;
		const origin = getLengthableOrigin(input);
		payload.issues.push({
			origin,
			code: "too_small",
			minimum: def.minimum,
			inclusive: true,
			input,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckLengthEquals = /*@__PURE__*/ $constructor("$ZodCheckLengthEquals", (inst, def) => {
	var _a;
	$ZodCheck.init(inst, def);
	(_a = inst._zod.def).when ?? (_a.when = _whenHasLength);
	inst._zod.check = (payload) => {
		const input = payload.value;
		const units = input.length;
		const length = typeof input === "string" && units >= def.length && units <= def.length * 2 ? codePointLength(input) : units;
		if (length === def.length) return;
		const origin = getLengthableOrigin(input);
		const tooBig = length > def.length;
		payload.issues.push({
			origin,
			...tooBig ? {
				code: "too_big",
				maximum: def.length
			} : {
				code: "too_small",
				minimum: def.length
			},
			inclusive: true,
			exact: true,
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckStringFormat = /*@__PURE__*/ $constructor("$ZodCheckStringFormat", (inst, def) => {
	var _a, _b;
	$ZodCheck.init(inst, def);
	if (def.pattern) (_a = inst._zod).check ?? (_a.check = (payload) => {
		def.pattern.lastIndex = 0;
		if (def.pattern.test(payload.value)) return;
		payload.issues.push({
			origin: "string",
			code: "invalid_format",
			format: def.format,
			input: payload.value,
			...def.pattern ? { pattern: def.pattern.toString() } : {},
			inst,
			continue: !def.abort
		});
	});
	else (_b = inst._zod).check ?? (_b.check = () => {});
});
const $ZodCheckRegex = /*@__PURE__*/ $constructor("$ZodCheckRegex", (inst, def) => {
	$ZodCheckStringFormat.init(inst, def);
	inst._zod.check = (payload) => {
		def.pattern.lastIndex = 0;
		if (def.pattern.test(payload.value)) return;
		payload.issues.push({
			origin: "string",
			code: "invalid_format",
			format: "regex",
			input: payload.value,
			pattern: def.pattern.toString(),
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckLowerCase = /*@__PURE__*/ $constructor("$ZodCheckLowerCase", (inst, def) => {
	def.pattern ?? (def.pattern = lowercase);
	$ZodCheckStringFormat.init(inst, def);
});
const $ZodCheckUpperCase = /*@__PURE__*/ $constructor("$ZodCheckUpperCase", (inst, def) => {
	def.pattern ?? (def.pattern = uppercase);
	$ZodCheckStringFormat.init(inst, def);
});
const $ZodCheckIncludes = /*@__PURE__*/ $constructor("$ZodCheckIncludes", (inst, def) => {
	$ZodCheck.init(inst, def);
	const escapedRegex = escapeRegex(def.includes);
	def.pattern = new RegExp(typeof def.position === "number" ? `^.{${def.position},}${escapedRegex}` : escapedRegex);
	inst._zod.check = (payload) => {
		if (payload.value.includes(def.includes, def.position)) return;
		payload.issues.push({
			origin: "string",
			code: "invalid_format",
			format: "includes",
			includes: def.includes,
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckStartsWith = /*@__PURE__*/ $constructor("$ZodCheckStartsWith", (inst, def) => {
	$ZodCheck.init(inst, def);
	const pattern = new RegExp(`^${escapeRegex(def.prefix)}.*`);
	def.pattern ?? (def.pattern = pattern);
	inst._zod.check = (payload) => {
		if (payload.value.startsWith(def.prefix)) return;
		payload.issues.push({
			origin: "string",
			code: "invalid_format",
			format: "starts_with",
			prefix: def.prefix,
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckEndsWith = /*@__PURE__*/ $constructor("$ZodCheckEndsWith", (inst, def) => {
	$ZodCheck.init(inst, def);
	const pattern = new RegExp(`.*${escapeRegex(def.suffix)}$`);
	def.pattern ?? (def.pattern = pattern);
	inst._zod.check = (payload) => {
		if (payload.value.endsWith(def.suffix)) return;
		payload.issues.push({
			origin: "string",
			code: "invalid_format",
			format: "ends_with",
			suffix: def.suffix,
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCheckOverwrite = /*@__PURE__*/ $constructor("$ZodCheckOverwrite", (inst, def) => {
	$ZodCheck.init(inst, def);
	inst._zod.check = (payload) => {
		payload.value = def.tx(payload.value);
	};
});
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/doc.js
var Doc = class {
	constructor(args = [], closed = {}) {
		this.content = [];
		this.indent = 0;
		this.args = args;
		this.closed = closed;
	}
	indented(fn) {
		this.indent += 1;
		try {
			fn(this);
		} finally {
			this.indent -= 1;
		}
	}
	write(arg) {
		if (typeof arg === "function") {
			arg(this, { execution: "sync" });
			arg(this, { execution: "async" });
			return;
		}
		const lines = arg.split("\n").filter((x) => x);
		const minIndent = Math.min(...lines.map((x) => x.length - x.trimStart().length));
		const dedented = lines.map((x) => x.slice(minIndent)).map((x) => " ".repeat(this.indent * 2) + x);
		for (const line of dedented) this.content.push(line);
	}
	compile() {
		const F = Function;
		const content = this?.content ?? [``];
		return new F(...Object.keys(this.closed), `return function (${this.args.join(", ")}) {\n${content.join("\n")}\n};`)(...Object.values(this.closed));
	}
};
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/versions.js
const version = {
	major: 4,
	minor: 6,
	patch: 7
};
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/schemas.js
const $ZodType = /*@__PURE__*/ $constructor("$ZodType", (inst, def) => {
	var _a;
	inst ?? (inst = {});
	inst._zod.def = def;
	inst._zod.bag = inst._zod.bag || {};
	inst._zod.version = version;
	const defChecks = inst._zod.def.checks;
	const checks = inst._zod.traits.has("$ZodCheck") ? [inst, ...defChecks ?? []] : defChecks?.length ? [...defChecks] : [];
	for (const ch of checks) for (const fn of ch._zod.onattach) fn(inst);
	if (checks.length === 0) {
		(_a = inst._zod).deferred ?? (_a.deferred = []);
		inst._zod.deferred?.push(() => {
			inst._zod.run = inst._zod.parse;
		});
	} else {
		const runChecks = (payload, checks, ctx) => {
			if (payload.memo) return payload;
			let isAborted = aborted(payload);
			let asyncResult;
			for (const ch of checks) {
				if (ch._zod.def.when) {
					if (explicitlyAborted(payload)) continue;
					if (!ch._zod.def.when(payload)) continue;
				} else if (isAborted) continue;
				const currLen = payload.issues.length;
				const _ = ch._zod.check(payload);
				if (_ instanceof Promise && ctx?.async === false) throw new $ZodAsyncError();
				if (asyncResult || _ instanceof Promise) asyncResult = (asyncResult ?? Promise.resolve()).then(async () => {
					await _;
					if (payload.issues.length === currLen) return;
					attachSchema(payload.issues, currLen, inst);
					if (!isAborted) isAborted = aborted(payload, currLen);
				});
				else {
					if (payload.issues.length === currLen) continue;
					attachSchema(payload.issues, currLen, inst);
					if (!isAborted) isAborted = aborted(payload, currLen);
				}
			}
			if (asyncResult) return asyncResult.then(() => {
				return payload;
			});
			return payload;
		};
		const handleCanaryResult = (canary, payload, ctx) => {
			if (aborted(canary)) {
				canary.aborted = true;
				return canary;
			}
			const checkResult = runChecks(payload, checks, ctx);
			if (checkResult instanceof Promise) {
				if (ctx.async === false) throw new $ZodAsyncError();
				return checkResult.then((checkResult) => inst._zod.parse(checkResult, ctx));
			}
			return inst._zod.parse(checkResult, ctx);
		};
		inst._zod.run = (payload, ctx) => {
			if (ctx.skipChecks) return inst._zod.parse(payload, ctx);
			if (ctx.direction === "backward") {
				const canary = inst._zod.parse({
					value: payload.value,
					issues: []
				}, {
					...ctx,
					skipChecks: true
				});
				if (canary instanceof Promise) return canary.then((canary) => {
					return handleCanaryResult(canary, payload, ctx);
				});
				return handleCanaryResult(canary, payload, ctx);
			}
			const result = inst._zod.parse(payload, ctx);
			if (result instanceof Promise) {
				if (ctx.async === false) throw new $ZodAsyncError();
				return result.then((result) => runChecks(result, checks, ctx));
			}
			return runChecks(result, checks, ctx);
		};
	}
}, {
	get "~standard"() {
		return hide(this, "~standard", standardProps(this));
	},
	set "~standard"(value) {
		own(this, "~standard", value);
	}
});
/** The Standard Schema surface for `inst`. Shared so wrappers can extend it without forcing it. */
const toStandardResult = (r, ctx) => r.issues.length ? { issues: r.issues.map((iss) => finalizeIssue(iss, ctx, config())) } : { value: r.value };
async function validateAsync(inst, value) {
	const ctx = { async: true };
	return toStandardResult(await inst._zod.run({
		value,
		issues: []
	}, ctx), ctx);
}
function standardProps(inst) {
	return {
		validate: (value) => {
			const ctx = { async: false };
			try {
				const r = inst._zod.run({
					value,
					issues: []
				}, ctx);
				if (!(r instanceof Promise)) return toStandardResult(r, ctx);
			} catch (_) {}
			return validateAsync(inst, value);
		},
		vendor: "zod",
		version: 1
	};
}
const $ZodString = /*@__PURE__*/ $constructor("$ZodString", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.pattern = def.pattern ?? anyString;
	inst._zod.parse = (payload, _) => {
		if (def.coerce) try {
			payload.value = String(payload.value);
		} catch (_) {}
		if (typeof payload.value === "string") return payload;
		payload.issues.push({
			expected: "string",
			code: "invalid_type",
			input: payload.value,
			inst
		});
		return payload;
	};
});
const $ZodStringFormat = /*@__PURE__*/ $constructor("$ZodStringFormat", (inst, def) => {
	$ZodCheckStringFormat.init(inst, def);
	$ZodString.init(inst, def);
});
const $ZodGUID = /*@__PURE__*/ $constructor("$ZodGUID", (inst, def) => {
	def.pattern ?? (def.pattern = guid);
	$ZodStringFormat.init(inst, def);
});
const $ZodUUID = /*@__PURE__*/ $constructor("$ZodUUID", (inst, def) => {
	if (def.version) {
		const v = {
			v1: 1,
			v2: 2,
			v3: 3,
			v4: 4,
			v5: 5,
			v6: 6,
			v7: 7,
			v8: 8
		}[def.version];
		if (v === void 0) throw new Error(`Invalid UUID version: "${def.version}"`);
		def.pattern ?? (def.pattern = uuid(v));
	} else def.pattern ?? (def.pattern = uuid());
	$ZodStringFormat.init(inst, def);
});
const $ZodEmail = /*@__PURE__*/ $constructor("$ZodEmail", (inst, def) => {
	def.pattern ?? (def.pattern = email);
	$ZodStringFormat.init(inst, def);
});
function canParseURL(input) {
	try {
		if (typeof URL !== "undefined" && typeof URL.canParse === "function") return URL.canParse(input);
		new URL(input);
		return true;
	} catch {
		return false;
	}
}
function validateURL(trimmed, def) {
	if (!("normalize" in def) && !("hostname" in def) && !("protocol" in def)) return canParseURL(trimmed) || 2;
	return parseURLObject(trimmed, def);
}
/** Parses a URL while preserving the non-normalizing HTTP guard. */
function parseURLObject(trimmed, def) {
	if (!def.normalize && def.protocol?.source === httpProtocol.source && !/^https?:\/\//i.test(trimmed)) return 1;
	try {
		if (typeof URL !== "undefined") {
			const URLStatic = URL;
			if (typeof URLStatic.parse === "function") return URLStatic.parse(trimmed) ?? 2;
		}
		return new URL(trimmed);
	} catch {
		return 2;
	}
}
const asciiTabOrNewline = /[\t\n\r]/g;
/** The URL parser deletes every ASCII tab, LF and CR from its input before it parses, so `new URL("https://exa\nmple.com")` reports on `example.com`. Applying the same deletion to the returned value closes the half of that divergence which can move the host; the parser's other rewrite, stripping C0 controls at the edges, cannot. */
function stripTabAndNewline(value) {
	return value.replace(asciiTabOrNewline, "");
}
function urlHostnameOk(url, hostname) {
	hostname.lastIndex = 0;
	return hostname.test(url.hostname);
}
function urlProtocolOk(url, protocol) {
	protocol.lastIndex = 0;
	return protocol.test(url.protocol.endsWith(":") ? url.protocol.slice(0, -1) : url.protocol);
}
const $ZodURL = /*@__PURE__*/ $constructor("$ZodURL", (inst, def) => {
	$ZodStringFormat.init(inst, def);
	inst._zod.check = (payload) => {
		try {
			const trimmed = payload.value.trim();
			const url = validateURL(trimmed, def);
			if (url === 1) {
				payload.issues.push({
					code: "invalid_format",
					format: "url",
					note: "Invalid URL format",
					input: payload.value,
					inst,
					continue: !def.abort
				});
				return;
			}
			if (url === 2) {
				payload.issues.push({
					code: "invalid_format",
					format: "url",
					input: payload.value,
					inst,
					continue: !def.abort
				});
				return;
			}
			if (url === true) {
				payload.value = stripTabAndNewline(trimmed);
				return;
			}
			if (def.hostname && !urlHostnameOk(url, def.hostname)) payload.issues.push({
				code: "invalid_format",
				format: "url",
				note: "Invalid hostname",
				pattern: def.hostname.source,
				input: payload.value,
				inst,
				continue: !def.abort
			});
			if (def.protocol && !urlProtocolOk(url, def.protocol)) payload.issues.push({
				code: "invalid_format",
				format: "url",
				note: "Invalid protocol",
				pattern: def.protocol.source,
				input: payload.value,
				inst,
				continue: !def.abort
			});
			payload.value = def.normalize ? url.href : stripTabAndNewline(trimmed);
			return;
		} catch (_) {
			payload.issues.push({
				code: "invalid_format",
				format: "url",
				input: payload.value,
				inst,
				continue: !def.abort
			});
		}
	};
});
const $ZodEmoji = /*@__PURE__*/ $constructor("$ZodEmoji", (inst, def) => {
	def.pattern ?? (def.pattern = emoji());
	$ZodStringFormat.init(inst, def);
});
const $ZodNanoID = /*@__PURE__*/ $constructor("$ZodNanoID", (inst, def) => {
	if (def.length !== void 0 && (!Number.isInteger(def.length) || def.length < 1)) throw new Error(`Invalid nanoid length: ${def.length}`);
	def.pattern ?? (def.pattern = def.length === void 0 ? nanoid : nanoidOfLength(def.length));
	$ZodStringFormat.init(inst, def);
});
/**
* @deprecated CUID v1 is deprecated by its authors due to information leakage
* (timestamps embedded in the id). Use {@link $ZodCUID2} instead.
* See https://github.com/paralleldrive/cuid.
*/
const $ZodCUID = /*@__PURE__*/ $constructor("$ZodCUID", (inst, def) => {
	def.pattern ?? (def.pattern = cuid);
	$ZodStringFormat.init(inst, def);
});
const $ZodCUID2 = /*@__PURE__*/ $constructor("$ZodCUID2", (inst, def) => {
	def.pattern ?? (def.pattern = cuid2);
	$ZodStringFormat.init(inst, def);
});
const $ZodULID = /*@__PURE__*/ $constructor("$ZodULID", (inst, def) => {
	def.pattern ?? (def.pattern = ulid);
	$ZodStringFormat.init(inst, def);
});
const $ZodXID = /*@__PURE__*/ $constructor("$ZodXID", (inst, def) => {
	def.pattern ?? (def.pattern = xid);
	$ZodStringFormat.init(inst, def);
});
const $ZodKSUID = /*@__PURE__*/ $constructor("$ZodKSUID", (inst, def) => {
	def.pattern ?? (def.pattern = ksuid);
	$ZodStringFormat.init(inst, def);
});
const $ZodISODateTime = /*@__PURE__*/ $constructor("$ZodISODateTime", (inst, def) => {
	def.pattern ?? (def.pattern = datetime(def));
	$ZodStringFormat.init(inst, def);
});
const $ZodISODate = /*@__PURE__*/ $constructor("$ZodISODate", (inst, def) => {
	def.pattern ?? (def.pattern = date);
	$ZodStringFormat.init(inst, def);
});
const $ZodISOTime = /*@__PURE__*/ $constructor("$ZodISOTime", (inst, def) => {
	def.pattern ?? (def.pattern = time$1(def));
	$ZodStringFormat.init(inst, def);
});
const $ZodISODuration = /*@__PURE__*/ $constructor("$ZodISODuration", (inst, def) => {
	def.pattern ?? (def.pattern = duration);
	$ZodStringFormat.init(inst, def);
});
const $ZodIPv4 = /*@__PURE__*/ $constructor("$ZodIPv4", (inst, def) => {
	def.pattern ?? (def.pattern = ipv4);
	$ZodStringFormat.init(inst, def);
});
/** An IPv6 address is written with hex digits, colons and dots, and nothing else. The guard is what makes the check below an IPv6 check: `new URL("http://[...]")` parses an authority, not an address, so `@` and `\` re-delimit it and `"::@1\\"` validates against the host `0.0.0.1`. The URL parser also deletes ASCII tab, LF and CR rather than failing, which is how `"::1\n"` validated as `::1`. */
const ipv6Alphabet = /^[0-9a-fA-F:.]+$/;
function isValidIPv6(value) {
	if (!ipv6Alphabet.test(value)) return false;
	return canParseURL(`http://[${value}]`);
}
const $ZodIPv6 = /*@__PURE__*/ $constructor("$ZodIPv6", (inst, def) => {
	def.pattern ?? (def.pattern = ipv6);
	$ZodStringFormat.init(inst, def);
	inst._zod.check = (payload) => {
		if (!isValidIPv6(payload.value)) payload.issues.push({
			code: "invalid_format",
			format: "ipv6",
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodCIDRv4 = /*@__PURE__*/ $constructor("$ZodCIDRv4", (inst, def) => {
	def.pattern ?? (def.pattern = cidrv4);
	$ZodStringFormat.init(inst, def);
});
function isValidCIDRv6(value) {
	const parts = value.split("/");
	if (parts.length !== 2) return false;
	const [address, prefix] = parts;
	if (!prefix) return false;
	const prefixNum = Number(prefix);
	if (`${prefixNum}` !== prefix) return false;
	if (prefixNum < 0 || prefixNum > 128) return false;
	return isValidIPv6(address);
}
const $ZodCIDRv6 = /*@__PURE__*/ $constructor("$ZodCIDRv6", (inst, def) => {
	def.pattern ?? (def.pattern = cidrv6);
	$ZodStringFormat.init(inst, def);
	inst._zod.check = (payload) => {
		if (!isValidCIDRv6(payload.value)) payload.issues.push({
			code: "invalid_format",
			format: "cidrv6",
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
function isValidBase64(data) {
	if (data === "") return true;
	if (/\s/.test(data)) return false;
	if (data.length % 4 !== 0) return false;
	try {
		atob(data);
		return true;
	} catch {
		return false;
	}
}
const base64Charset = /^[0-9a-zA-Z+/]*={0,2}$/;
const $ZodBase64 = /*@__PURE__*/ $constructor("$ZodBase64", (inst, def) => {
	def.pattern ?? (def.pattern = base64Charset);
	$ZodStringFormat.init(inst, def);
	inst._zod.check = (payload) => {
		if (isValidBase64(payload.value)) return;
		payload.issues.push({
			code: "invalid_format",
			format: "base64",
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const base64urlCharset = /^[A-Za-z0-9_-]*$/;
function isValidBase64URL(data) {
	if (!base64urlCharset.test(data)) return false;
	const base64 = data.replace(/[-_]/g, (c) => c === "-" ? "+" : "/");
	return isValidBase64(base64.padEnd(Math.ceil(base64.length / 4) * 4, "="));
}
const $ZodBase64URL = /*@__PURE__*/ $constructor("$ZodBase64URL", (inst, def) => {
	def.pattern ?? (def.pattern = base64urlCharset);
	$ZodStringFormat.init(inst, def);
	inst._zod.check = (payload) => {
		if (isValidBase64URL(payload.value)) return;
		payload.issues.push({
			code: "invalid_format",
			format: "base64url",
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodE164 = /*@__PURE__*/ $constructor("$ZodE164", (inst, def) => {
	def.pattern ?? (def.pattern = e164);
	$ZodStringFormat.init(inst, def);
});
function isValidJWT(token, algorithm = null) {
	try {
		const tokensParts = token.split(".");
		if (tokensParts.length !== 3) return false;
		const [header] = tokensParts;
		if (!header) return false;
		const parsedHeader = JSON.parse(atob(header));
		if ("typ" in parsedHeader && parsedHeader?.typ !== "JWT") return false;
		if (!parsedHeader.alg) return false;
		if (algorithm && (!("alg" in parsedHeader) || parsedHeader.alg !== algorithm)) return false;
		return true;
	} catch {
		return false;
	}
}
const $ZodJWT = /*@__PURE__*/ $constructor("$ZodJWT", (inst, def) => {
	$ZodStringFormat.init(inst, def);
	inst._zod.check = (payload) => {
		if (isValidJWT(payload.value, def.alg)) return;
		payload.issues.push({
			code: "invalid_format",
			format: "jwt",
			input: payload.value,
			inst,
			continue: !def.abort
		});
	};
});
const $ZodNumber = /*@__PURE__*/ $constructor("$ZodNumber", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.pattern = number$2;
	inst._zod.parse = (payload, _ctx) => {
		if (def.coerce) try {
			payload.value = Number(payload.value);
		} catch (_) {}
		const input = payload.value;
		if (typeof input === "number" && !Number.isNaN(input) && Number.isFinite(input)) return payload;
		const received = typeof input === "number" ? Number.isNaN(input) ? "NaN" : !Number.isFinite(input) ? String(input) : void 0 : void 0;
		payload.issues.push({
			expected: "number",
			code: "invalid_type",
			input,
			inst,
			...received ? { received } : {}
		});
		return payload;
	};
});
const $ZodNumberFormat = /*@__PURE__*/ $constructor("$ZodNumberFormat", (inst, def) => {
	$ZodCheckNumberFormat.init(inst, def);
	$ZodNumber.init(inst, def);
});
const $ZodBoolean = /*@__PURE__*/ $constructor("$ZodBoolean", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.pattern = boolean$1;
	inst._zod.parse = (payload, _ctx) => {
		if (def.coerce) try {
			payload.value = Boolean(payload.value);
		} catch (_) {}
		const input = payload.value;
		if (typeof input === "boolean") return payload;
		payload.issues.push({
			expected: "boolean",
			code: "invalid_type",
			input,
			inst
		});
		return payload;
	};
});
const $ZodAny = /*@__PURE__*/ $constructor("$ZodAny", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.parse = (payload) => payload;
});
const $ZodUnknown = /*@__PURE__*/ $constructor("$ZodUnknown", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.parse = (payload) => payload;
});
const $ZodNever = /*@__PURE__*/ $constructor("$ZodNever", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.parse = (payload, _ctx) => {
		payload.issues.push({
			expected: "never",
			code: "invalid_type",
			input: payload.value,
			inst
		});
		return payload;
	};
});
function capSize(inst, size) {
	const caps = sizeCaps(inst._zod.def.checks);
	if (!caps.length) return;
	const cap = Math.min(...caps.map((c) => c[0]));
	const parse = inst._zod.parse;
	inst._zod.parse = (payload, ctx) => {
		const n = size(payload.value);
		if (n > cap && !ctx?.skipChecks && ctx?.direction !== "backward") {
			for (const [max, ch] of sizeCaps(inst._zod.def.checks)) if (n > max && ch._zod.def.when(payload)) {
				const start = payload.issues.length;
				ch._zod.check(payload);
				payload.issues[start].continue = false;
				attachSchema(payload.issues, start, inst);
				return payload;
			}
		}
		return parse(payload, ctx);
	};
}
const arraySize = (input) => Array.isArray(input) ? input.length : -1;
function handleArrayResult(result, final, index) {
	if (result.issues.length) final.issues.push(...prefixIssues(index, result.issues));
	final.value[index] = result.value;
}
const $ZodArray = /*@__PURE__*/ $constructor("$ZodArray", (inst, def) => {
	$ZodType.init(inst, def);
	const memo = globalConfig.memoizer;
	memo?.attach(inst);
	inst._zod.parse = (payload, ctx) => {
		const input = payload.value;
		if (!Array.isArray(input)) {
			payload.issues.push({
				expected: "array",
				code: "invalid_type",
				input,
				inst
			});
			return payload;
		}
		payload.value = memo ? memo.alloc(inst, payload, Array(input.length), ctx) : Array(input.length);
		const proms = [];
		const abortEarly = ctx?.abortEarly;
		for (let i = 0; i < input.length; i++) {
			const item = input[i];
			const result = def.element._zod.run({
				value: item,
				issues: []
			}, ctx);
			if (result instanceof Promise) proms.push(result.then((result) => handleArrayResult(result, payload, i)));
			else {
				handleArrayResult(result, payload, i);
				if (abortEarly && result.issues.length !== 0 && aborted(result)) break;
			}
		}
		if (proms.length) return Promise.all(proms).then(() => payload);
		return payload;
	};
	capSize(inst, arraySize);
});
function handlePropertyResult(result, final, key, input, optin, optout) {
	const isPresent = key in input;
	const isOptionalOut = optout === "optional";
	if (!isPresent && isOptionalOut && optin === "optional") return;
	if (result.issues.length) {
		if (optin !== void 0 && isOptionalOut && !isPresent) return;
		final.issues.push(...prefixIssues(key, result.issues));
	}
	if (!isPresent && optin === void 0) {
		if (!result.issues.length) final.issues.push({
			code: "invalid_type",
			expected: "nonoptional",
			input: void 0,
			path: [key]
		});
		return;
	}
	if (result.value === void 0) {
		if (isPresent || optin === "defaulted" && !isOptionalOut) final.value[key] = void 0;
	} else final.value[key] = result.value;
}
const NO_SYMBOL_KEYS = [];
function normalizeDef(def) {
	const keys = Object.keys(def.shape);
	const ownSymbols = Object.getOwnPropertySymbols(def.shape);
	const symbolKeys = ownSymbols.length ? ownSymbols : NO_SYMBOL_KEYS;
	const allKeys = symbolKeys.length ? [...keys, ...symbolKeys] : keys;
	for (const k of allKeys) if (!def.shape?.[k]?._zod?.traits?.has("$ZodType")) throw new Error(`Invalid element at key "${String(k)}": expected a Zod schema`);
	const okeys = optionalKeys(def.shape);
	return {
		...def,
		allKeys,
		symbolKeys,
		keySet: new Set(keys),
		numKeys: keys.length,
		optionalKeys: new Set(okeys)
	};
}
function handleCatchall(proms, input, payload, ctx, def, inst, abortEarly) {
	const unrecognized = [];
	const keySet = def.keySet;
	const _catchall = def.catchall._zod;
	const t = _catchall.def.type;
	const optin = _catchall.optin;
	const optout = _catchall.optout;
	let seen = 0;
	for (const key in input) {
		if (abortEarly && payload.issues.length !== seen) {
			if (aborted(payload, seen)) break;
			seen = payload.issues.length;
		}
		if (keySet.has(key)) continue;
		if (key === "__proto__") {
			if (t === "never") unrecognized.push(key);
			continue;
		}
		if (t === "never") {
			unrecognized.push(key);
			continue;
		}
		const r = _catchall.run({
			value: input[key],
			issues: []
		}, ctx);
		if (r instanceof Promise) proms.push(r.then((r) => handlePropertyResult(r, payload, key, input, optin, optout)));
		else handlePropertyResult(r, payload, key, input, optin, optout);
	}
	if (unrecognized.length) payload.issues.push({
		code: "unrecognized_keys",
		keys: unrecognized,
		input,
		inst,
		continue: true
	});
	if (!proms.length) return payload;
	return Promise.all(proms).then(() => {
		return payload;
	});
}
const $ZodObject = /*@__PURE__*/ $constructor("$ZodObject", (inst, def) => {
	$ZodType.init(inst, def);
	const desc = Object.getOwnPropertyDescriptor(def, "shape");
	const sh = desc?.get ? desc.get.raw : def.shape ?? {};
	if (sh) {
		const get = () => {
			const newSh = { ...sh };
			Object.defineProperty(def, "shape", { value: newSh });
			get.raw = newSh;
			return newSh;
		};
		get.raw = sh;
		Object.defineProperty(def, "shape", { get });
	}
	const _normalized = cached(() => normalizeDef(def));
	defineLazyInternal(inst, "propValues", (zod) => {
		const shape = zod.def.shape;
		const propValues = {};
		for (const key in shape) {
			const field = shape[key]._zod;
			if (field.values) {
				if (!Object.prototype.hasOwnProperty.call(propValues, key)) assignProp(propValues, key, /* @__PURE__ */ new Set());
				for (const v of field.values) propValues[key].add(v);
				if (field.optin !== void 0) propValues[key].add(void 0);
			}
		}
		return propValues;
	});
	const isObject$1 = isObject;
	const catchall = def.catchall;
	let value;
	const memo = globalConfig.memoizer;
	memo?.attach(inst);
	inst._zod.parse = (payload, ctx) => {
		value ?? (value = _normalized.value);
		const input = payload.value;
		if (!isObject$1(input)) {
			payload.issues.push({
				expected: "object",
				code: "invalid_type",
				input,
				inst
			});
			return payload;
		}
		payload.value = memo ? memo.alloc(inst, payload, {}, ctx) : {};
		const proms = [];
		const shape = value.shape;
		const abortEarly = ctx?.abortEarly;
		let seen = payload.issues.length;
		for (const key of value.allKeys) {
			if (abortEarly && payload.issues.length !== seen) {
				if (aborted(payload, seen)) break;
				seen = payload.issues.length;
			}
			if (key === "__proto__") continue;
			const el = shape[key];
			const optin = el._zod.optin;
			const optout = el._zod.optout;
			const r = el._zod.run({
				value: input[key],
				issues: []
			}, ctx);
			if (r instanceof Promise) proms.push(r.then((r) => handlePropertyResult(r, payload, key, input, optin, optout)));
			else handlePropertyResult(r, payload, key, input, optin, optout);
		}
		if (!catchall) return proms.length ? Promise.all(proms).then(() => payload) : payload;
		return handleCatchall(proms, input, payload, ctx, _normalized.value, inst, abortEarly === true);
	};
});
const $ZodObjectJIT = /*@__PURE__*/ $constructor("$ZodObjectJIT", (inst, def) => {
	$ZodObject.init(inst, def);
	const superParse = inst._zod.parse;
	const _normalized = cached(() => normalizeDef(def));
	const memo = globalConfig.memoizer;
	const generateFastpass = (shape) => {
		const normalized = _normalized.value;
		const syms = normalized.symbolKeys;
		const doc = new Doc(["payload", "ctx"], {
			shape,
			inst,
			memo,
			syms
		});
		const parseStr = (k) => `shape[${k}]._zod.run({ value: input[${k}], issues: [] }, ctx)`;
		const prefixStr = (id, k) => `
          let ${id}_ab = false;
          for (let i = 0; i < ${id}.issues.length; i++) {
            const iss = ${id}.issues[i];
            iss.path = iss.path ? [${k}, ...iss.path] : [${k}];
            payload.issues.push(iss);
            if (iss.continue !== true) ${id}_ab = true;
          }
          if (${id}_ab && ctx && ctx.abortEarly) {
            payload.value = newResult;
            return payload;
          }`;
		doc.write(`const input = payload.value;`);
		const ids = Object.create(null);
		let counter = 0;
		for (const key of normalized.allKeys) ids[key] = `key_${counter++}`;
		doc.write(memo ? `const newResult = memo.alloc(inst, payload, {}, ctx);` : `const newResult = {};`);
		for (const key of normalized.allKeys) {
			if (key === "__proto__") continue;
			const id = ids[key];
			const k = typeof key === "symbol" ? `syms[${syms.indexOf(key)}]` : esc(key);
			const isPresent = `${k} in input`;
			const schema = shape[key];
			const optin = schema?._zod?.optin;
			const isOptionalIn = optin !== void 0;
			const isOptionalOut = schema?._zod?.optout === "optional";
			doc.write(`const ${id} = ${parseStr(k)};`);
			if (isOptionalIn && isOptionalOut) {
				const assign = optin === "optional" ? `${id}_present` : `${id}.value !== undefined || ${id}_present`;
				doc.write(`
        const ${id}_present = ${isPresent};
        if (!${id}.issues.length || ${id}_present) {
          if (${id}.issues.length) {${prefixStr(id, k)}
          }

          if (${assign}) {
            newResult[${k}] = ${id}.value;
          }
        }

      `);
			} else if (!isOptionalIn) doc.write(`
        const ${id}_present = ${isPresent};
        if (${id}.issues.length) {${prefixStr(id, k)}
        }
        if (!${id}_present && !${id}.issues.length) {
          payload.issues.push({
            code: "invalid_type",
            expected: "nonoptional",
            input: undefined,
            path: [${k}]
          });
          if (ctx && ctx.abortEarly) {
            payload.value = newResult;
            return payload;
          }
        }

        if (${id}_present) {
          newResult[${k}] = ${id}.value;
        }

      `);
			else {
				doc.write(`
        if (${id}.issues.length) {${prefixStr(id, k)}
        }
      `);
				if (optin === "defaulted") doc.write(`newResult[${k}] = ${id}.value;`);
				else doc.write(`
        if (${id}.value !== undefined || ${isPresent}) {
          newResult[${k}] = ${id}.value;
        }
      `);
			}
		}
		doc.write(`payload.value = newResult;`);
		doc.write(`return payload;`);
		return doc.compile();
	};
	let fastpass;
	const isObject$2 = isObject;
	const jit = !globalConfig.jitless;
	const fastEnabled = jit && allowsEval.value;
	const catchall = def.catchall;
	let value;
	inst._zod.parse = (payload, ctx) => {
		value ?? (value = _normalized.value);
		const input = payload.value;
		if (!isObject$2(input)) {
			payload.issues.push({
				expected: "object",
				code: "invalid_type",
				input,
				inst
			});
			return payload;
		}
		if (jit && fastEnabled && ctx?.async === false && ctx.jitless !== true) {
			if (!fastpass) fastpass = generateFastpass(def.shape);
			payload = fastpass(payload, ctx);
			if (!catchall) return payload;
			return handleCatchall([], input, payload, ctx, value, inst, ctx?.abortEarly === true);
		}
		return superParse(payload, ctx);
	};
});
function handleUnionResults(results, final, inst, ctx) {
	for (const result of results) if (result.issues.length === 0) {
		final.value = result.value;
		return final;
	}
	const nonaborted = results.filter((r) => !aborted(r));
	if (nonaborted.length === 1) {
		final.value = nonaborted[0].value;
		return nonaborted[0];
	}
	final.issues.push({
		code: "invalid_union",
		input: final.value,
		inst,
		errors: results.map((result) => result.issues.map((iss) => finalizeIssue(iss, ctx, config())))
	});
	return final;
}
const $ZodUnion = /*@__PURE__*/ $constructor("$ZodUnion", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazyInternal(inst, "optin", (zod) => zod.def.options.some((o) => o._zod.optin === "defaulted") ? "defaulted" : zod.def.options.some((o) => o._zod.optin !== void 0) ? "optional" : void 0);
	defineLazyInternal(inst, "optout", (zod) => zod.def.options.some((o) => o._zod.optout === "optional") ? "optional" : void 0);
	defineLazyInternal(inst, "values", (zod) => {
		if (zod.def.options.every((o) => o._zod.values)) return new Set(zod.def.options.flatMap((option) => Array.from(option._zod.values)));
	});
	defineLazyInternal(inst, "pattern", (zod) => {
		if (zod.def.options.every((o) => o._zod.pattern)) {
			const patterns = zod.def.options.map((o) => o._zod.pattern);
			return new RegExp(`^(${patterns.map((p) => cleanRegex(p.source)).join("|")})$`);
		}
	});
	const first = def.options.length === 1 ? def.options[0]._zod.run : null;
	inst._zod.parse = (payload, ctx) => {
		if (first) return first(payload, ctx);
		let async = false;
		const results = [];
		for (const option of def.options) {
			const result = option._zod.run({
				value: payload.value,
				issues: []
			}, ctx);
			if (result instanceof Promise) {
				results.push(result);
				async = true;
			} else {
				if (result.issues.length === 0) return result;
				results.push(result);
			}
		}
		if (!async) return handleUnionResults(results, payload, inst, ctx);
		return Promise.all(results).then((results) => {
			return handleUnionResults(results, payload, inst, ctx);
		});
	};
});
function discriminatorMap(def) {
	const map = /* @__PURE__ */ new Map();
	for (const option of def.options) {
		const values = option._zod.propValues?.[def.discriminator];
		if (!values || values.size === 0) throw new Error(`Invalid discriminated union option at index "${def.options.indexOf(option)}"`);
		for (const value of values) if (map.has(value)) {
			if (value !== void 0) throw new Error(`Duplicate discriminator value "${String(value)}"`);
			map.set(value, null);
		} else map.set(value, option);
	}
	return map;
}
const $ZodDiscriminatedUnion = /*@__PURE__*/ $constructor("$ZodDiscriminatedUnion", (inst, def) => {
	def.inclusive = false;
	$ZodUnion.init(inst, def);
	const _super = inst._zod.parse;
	defineLazyInternal(inst, "propValues", (zod) => {
		const propValues = {};
		let undefinedCount = 0;
		for (const option of zod.def.options) {
			const pv = option._zod.propValues;
			if (!pv || Object.keys(pv).length === 0) throw new Error(`Invalid discriminated union option at index "${zod.def.options.indexOf(option)}"`);
			if (pv[zod.def.discriminator]?.has(void 0)) undefinedCount++;
			for (const [k, v] of Object.entries(pv)) {
				if (!Object.prototype.hasOwnProperty.call(propValues, k)) assignProp(propValues, k, /* @__PURE__ */ new Set());
				for (const val of v) propValues[k].add(val);
			}
		}
		if (!zod.def.unionFallback && undefinedCount > 1) propValues[zod.def.discriminator]?.delete(void 0);
		return propValues;
	});
	def.options.forEach((option, i) => {
		const propShape = rawShape(option._zod.def);
		if (propShape && !Object.prototype.hasOwnProperty.call(propShape, def.discriminator)) throw new Error(`Invalid discriminated union option at index "${i}"`);
	});
	const disc = cached(() => discriminatorMap(def));
	inst._zod.parse = (payload, ctx) => {
		const input = payload.value;
		if (!isObject(input)) {
			payload.issues.push({
				code: "invalid_type",
				expected: "object",
				input,
				inst
			});
			return payload;
		}
		const value = input?.[def.discriminator];
		const opt = disc.value.get(value);
		if (opt && (value !== void 0 || ctx.direction !== "backward")) return opt._zod.run(payload, ctx);
		if (def.unionFallback || ctx.direction === "backward") return _super(payload, ctx);
		payload.issues.push({
			code: "invalid_union",
			errors: [],
			note: "No matching discriminator",
			discriminator: def.discriminator,
			options: Array.from(disc.value.keys()).filter((value) => disc.value.get(value) !== null),
			input,
			path: [def.discriminator],
			inst
		});
		return payload;
	};
});
const $ZodIntersection = /*@__PURE__*/ $constructor("$ZodIntersection", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.parse = (payload, ctx) => {
		const input = payload.value;
		const left = def.left._zod.run({
			value: input,
			issues: []
		}, ctx);
		const right = def.right._zod.run({
			value: input,
			issues: []
		}, ctx);
		if (left instanceof Promise || right instanceof Promise) return Promise.all([left, right]).then(([left, right]) => {
			return handleIntersectionResults(payload, left, right);
		});
		return handleIntersectionResults(payload, left, right);
	};
});
function mergeValues(a, b) {
	if (a === b) return {
		valid: true,
		data: a
	};
	if (a instanceof Date && b instanceof Date && +a === +b) return {
		valid: true,
		data: a
	};
	if (isPlainObject(a) && isPlainObject(b)) {
		const bKeys = Object.keys(b);
		const sharedKeys = Object.keys(a).filter((key) => bKeys.indexOf(key) !== -1);
		const newObj = {
			...a,
			...b
		};
		if (Object.prototype.hasOwnProperty.call(newObj, "__proto__")) delete newObj.__proto__;
		for (const key of sharedKeys) {
			if (key === "__proto__") continue;
			const sharedValue = mergeValues(a[key], b[key]);
			if (!sharedValue.valid) return {
				valid: false,
				mergeErrorPath: [key, ...sharedValue.mergeErrorPath]
			};
			newObj[key] = sharedValue.data;
		}
		return {
			valid: true,
			data: newObj
		};
	}
	if (Array.isArray(a) && Array.isArray(b)) {
		if (a.length !== b.length) return {
			valid: false,
			mergeErrorPath: []
		};
		const newArray = [];
		for (let index = 0; index < a.length; index++) {
			const itemA = a[index];
			const itemB = b[index];
			const sharedValue = mergeValues(itemA, itemB);
			if (!sharedValue.valid) return {
				valid: false,
				mergeErrorPath: [index, ...sharedValue.mergeErrorPath]
			};
			newArray.push(sharedValue.data);
		}
		return {
			valid: true,
			data: newArray
		};
	}
	return {
		valid: false,
		mergeErrorPath: []
	};
}
function handleIntersectionResults(result, left, right) {
	const unrecKeys = /* @__PURE__ */ new Map();
	let unrecIssue;
	const keyIssues = /* @__PURE__ */ new Map();
	const collect = (iss, side) => {
		let keys;
		if (iss.code === "unrecognized_keys" && !iss.path?.length) {
			unrecIssue ?? (unrecIssue = iss);
			keys = iss.keys;
		} else if (iss.code === "invalid_key" && iss.origin === "record" && iss.path?.length === 1) {
			const k = String(iss.path[0]);
			if (!keyIssues.has(k)) keyIssues.set(k, iss);
			keys = [k];
		} else return false;
		for (const k of keys) {
			if (!unrecKeys.has(k)) unrecKeys.set(k, {});
			unrecKeys.get(k)[side] = true;
		}
		return true;
	};
	for (const iss of left.issues) if (!collect(iss, "l")) result.issues.push(iss);
	for (const iss of right.issues) if (!collect(iss, "r")) result.issues.push(iss);
	const bothKeys = [...unrecKeys].filter(([, f]) => f.l && f.r).map(([k]) => k);
	if (bothKeys.length) {
		const aggregated = unrecIssue ? bothKeys.filter((k) => unrecIssue.keys.includes(k)) : [];
		if (aggregated.length) result.issues.push({
			...unrecIssue,
			keys: aggregated
		});
		for (const k of bothKeys) if (!aggregated.includes(k) && keyIssues.has(k)) result.issues.push(keyIssues.get(k));
	}
	const merged = mergeValues(left.value, right.value);
	if (!merged.valid) {
		if (aborted(result)) return result;
		throw new Error(`Unmergable intersection. Error path: ${JSON.stringify(merged.mergeErrorPath)}`);
	}
	result.value = merged.data;
	return result;
}
const $ZodRecord = /*@__PURE__*/ $constructor("$ZodRecord", (inst, def) => {
	$ZodType.init(inst, def);
	const memo = globalConfig.memoizer;
	memo?.attach(inst);
	inst._zod.parse = (payload, ctx) => {
		const input = payload.value;
		if (!isPlainObject(input)) {
			payload.issues.push({
				expected: "record",
				code: "invalid_type",
				input,
				inst
			});
			return payload;
		}
		const proms = [];
		const values = def.keyType._zod.values;
		if (values && !def.partial) {
			payload.value = memo ? memo.alloc(inst, payload, {}, ctx) : {};
			const recordKeys = /* @__PURE__ */ new Set();
			for (const key of values) if (typeof key === "string" || typeof key === "number" || typeof key === "symbol") {
				recordKeys.add(typeof key === "number" ? key.toString() : key);
				if (key === "__proto__") continue;
				const keyResult = def.keyType._zod.run({
					value: key,
					issues: []
				}, ctx);
				if (keyResult instanceof Promise) throw new Error("Async schemas not supported in object keys currently");
				if (keyResult.issues.length) {
					payload.issues.push({
						code: "invalid_key",
						origin: "record",
						issues: keyResult.issues.map((iss) => finalizeIssue(iss, ctx, config())),
						input: key,
						path: [key],
						inst
					});
					continue;
				}
				const outKey = keyResult.value;
				if (outKey === "__proto__") continue;
				const result = def.valueType._zod.run({
					value: input[key],
					issues: []
				}, ctx);
				if (result instanceof Promise) proms.push(result.then((result) => {
					if (result.issues.length) payload.issues.push(...prefixIssues(key, result.issues));
					payload.value[outKey] = result.value;
				}));
				else {
					if (result.issues.length) payload.issues.push(...prefixIssues(key, result.issues));
					payload.value[outKey] = result.value;
				}
			}
			let unrecognized;
			for (const key in input) if (!recordKeys.has(key)) {
				if (def.mode === "loose") {
					if (key === "__proto__") continue;
					payload.value[key] = input[key];
				} else {
					unrecognized = unrecognized ?? [];
					unrecognized.push(key);
				}
			}
			if (unrecognized && unrecognized.length > 0) payload.issues.push({
				code: "unrecognized_keys",
				input,
				inst,
				keys: unrecognized,
				continue: true
			});
		} else {
			payload.value = memo ? memo.alloc(inst, payload, {}, ctx) : {};
			let unrecognized;
			for (const key of Reflect.ownKeys(input)) {
				if (key === "__proto__") continue;
				if (!Object.prototype.propertyIsEnumerable.call(input, key)) continue;
				let keyResult = def.keyType._zod.run({
					value: key,
					issues: []
				}, ctx);
				if (keyResult instanceof Promise) throw new Error("Async schemas not supported in object keys currently");
				if (typeof key === "string" && number$2.test(key) && keyResult.issues.length) {
					const retryResult = def.keyType._zod.run({
						value: Number(key),
						issues: []
					}, ctx);
					if (retryResult instanceof Promise) throw new Error("Async schemas not supported in object keys currently");
					if (retryResult.issues.length === 0) keyResult = retryResult;
				}
				if (keyResult.issues.length) {
					if (def.mode === "loose") payload.value[key] = input[key];
					else if (values) {
						unrecognized = unrecognized ?? [];
						unrecognized.push(key);
					} else payload.issues.push({
						code: "invalid_key",
						origin: "record",
						issues: keyResult.issues.map((iss) => finalizeIssue(iss, ctx, config())),
						input: key,
						path: [key],
						inst
					});
					continue;
				}
				const outKey = keyResult.value;
				if (outKey === "__proto__") continue;
				const result = def.valueType._zod.run({
					value: input[key],
					issues: []
				}, ctx);
				if (result instanceof Promise) proms.push(result.then((result) => {
					if (result.issues.length) payload.issues.push(...prefixIssues(key, result.issues));
					payload.value[outKey] = result.value;
				}));
				else {
					if (result.issues.length) payload.issues.push(...prefixIssues(key, result.issues));
					payload.value[outKey] = result.value;
				}
			}
			if (unrecognized && unrecognized.length > 0) payload.issues.push({
				code: "unrecognized_keys",
				input,
				inst,
				keys: unrecognized,
				continue: true
			});
		}
		if (proms.length) return Promise.all(proms).then(() => payload);
		return payload;
	};
});
const $ZodEnum = /*@__PURE__*/ $constructor("$ZodEnum", (inst, def) => {
	$ZodType.init(inst, def);
	const values = getEnumValues$1(def.entries);
	const valuesSet = new Set(values);
	inst._zod.values = valuesSet;
	defineLazyInternal(inst, "pattern", (zod) => {
		const patternValues = getEnumValues$1(zod.def.entries).filter((k) => propertyKeyTypes.has(typeof k));
		return new RegExp(patternValues.length ? `^(${patternValues.map((o) => escapeRegex(o.toString())).join("|")})$` : "^[^\\s\\S]$");
	});
	inst._zod.parse = (payload, _ctx) => {
		const input = payload.value;
		if (valuesSet.has(input)) return payload;
		payload.issues.push({
			code: "invalid_value",
			values,
			input,
			inst
		});
		return payload;
	};
});
const $ZodLiteral = /*@__PURE__*/ $constructor("$ZodLiteral", (inst, def) => {
	$ZodType.init(inst, def);
	const values = new Set(def.values);
	inst._zod.values = values;
	defineLazyInternal(inst, "pattern", (zod) => {
		const vals = zod.def.values;
		return new RegExp(vals.length ? `^(${vals.map((o) => typeof o === "string" ? escapeRegex(o) : o ? escapeRegex(o.toString()) : String(o)).join("|")})$` : "^[^\\s\\S]$");
	});
	inst._zod.parse = (payload, _ctx) => {
		const input = payload.value;
		if (values.has(input)) return payload;
		payload.issues.push({
			code: "invalid_value",
			values: def.values,
			input,
			inst
		});
		return payload;
	};
});
const $ZodTransform = /*@__PURE__*/ $constructor("$ZodTransform", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.optin = "optional";
	globalConfig.memoizer?.guard(inst);
	inst._zod.parse = (payload, ctx) => {
		if (ctx.direction === "backward") throw new $ZodEncodeError(inst.constructor.name);
		const _out = def.transform(payload.value, payload);
		if (ctx.async) return (_out instanceof Promise ? _out : Promise.resolve(_out)).then((output) => {
			payload.value = output;
			return payload;
		});
		if (_out instanceof Promise) throw new $ZodAsyncError();
		payload.value = _out;
		return payload;
	};
});
function handleOptionalResult(payload, result) {
	payload.value = result.issues.length ? void 0 : result.value;
	return payload;
}
const $ZodOptional = /*@__PURE__*/ $constructor("$ZodOptional", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazyInternal(inst, "optin", (zod) => zod.def.innerType._zod.optin === "defaulted" ? "defaulted" : "optional");
	inst._zod.optout = "optional";
	defineLazyInternal(inst, "values", (zod) => {
		const values = zod.def.innerType._zod.values;
		return values ? /* @__PURE__ */ new Set([...values, void 0]) : void 0;
	});
	defineLazyInternal(inst, "pattern", (zod) => {
		const pattern = zod.def.innerType._zod.pattern;
		return pattern ? new RegExp(`^(${cleanRegex(pattern.source)})?$`) : void 0;
	});
	inst._zod.parse = (payload, ctx) => {
		if (payload.value === void 0) {
			if (def.innerType._zod.optin !== "defaulted") return payload;
			const result = def.innerType._zod.run({
				value: payload.value,
				issues: []
			}, ctx);
			if (result instanceof Promise) return result.then((result) => handleOptionalResult(payload, result));
			return handleOptionalResult(payload, result);
		}
		return def.innerType._zod.run(payload, ctx);
	};
});
const $ZodExactOptional = /*@__PURE__*/ $constructor("$ZodExactOptional", (inst, def) => {
	$ZodOptional.init(inst, def);
	defineLazyInternal(inst, "values", (zod) => zod.def.innerType._zod.values);
	defineLazyInternal(inst, "pattern", (zod) => zod.def.innerType._zod.pattern);
	inst._zod.parse = (payload, ctx) => {
		return def.innerType._zod.run(payload, ctx);
	};
});
const $ZodNullable = /*@__PURE__*/ $constructor("$ZodNullable", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazyInternal(inst, "optin", (zod) => zod.def.innerType._zod.optin);
	defineLazyInternal(inst, "optout", (zod) => zod.def.innerType._zod.optout);
	defineLazyInternal(inst, "pattern", (zod) => {
		const pattern = zod.def.innerType._zod.pattern;
		return pattern ? new RegExp(`^(${cleanRegex(pattern.source)}|null)$`) : void 0;
	});
	defineLazyInternal(inst, "values", (zod) => {
		return zod.def.innerType._zod.values ? /* @__PURE__ */ new Set([...zod.def.innerType._zod.values, null]) : void 0;
	});
	inst._zod.parse = (payload, ctx) => {
		if (payload.value === null) return payload;
		return def.innerType._zod.run(payload, ctx);
	};
});
const $ZodDefault = /*@__PURE__*/ $constructor("$ZodDefault", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.optin = "defaulted";
	defineLazyInternal(inst, "values", (zod) => zod.def.innerType._zod.values);
	inst._zod.parse = (payload, ctx) => {
		if (ctx.direction === "backward") return def.innerType._zod.run(payload, ctx);
		if (payload.value === void 0) {
			payload.value = def.defaultValue;
			/**
			* $ZodDefault returns the default value immediately in forward direction.
			* It doesn't pass the default value into the validator ("prefault"). There's no reason to pass the default value through validation. The validity of the default is enforced by TypeScript statically. Otherwise, it's the responsibility of the user to ensure the default is valid. In the case of pipes with divergent in/out types, you can specify the default on the `in` schema of your ZodPipe to set a "prefault" for the pipe.   */
			return payload;
		}
		const result = def.innerType._zod.run(payload, ctx);
		if (result instanceof Promise) return result.then((result) => handleDefaultResult(result, def));
		return handleDefaultResult(result, def);
	};
});
function handleDefaultResult(payload, def) {
	if (payload.value === void 0) payload.value = def.defaultValue;
	return payload;
}
const $ZodPrefault = /*@__PURE__*/ $constructor("$ZodPrefault", (inst, def) => {
	$ZodType.init(inst, def);
	inst._zod.optin = "defaulted";
	defineLazyInternal(inst, "values", (zod) => zod.def.innerType._zod.values);
	inst._zod.parse = (payload, ctx) => {
		if (ctx.direction === "backward") return def.innerType._zod.run(payload, ctx);
		if (payload.value === void 0) payload.value = def.defaultValue;
		return def.innerType._zod.run(payload, ctx);
	};
});
const $ZodNonOptional = /*@__PURE__*/ $constructor("$ZodNonOptional", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazyInternal(inst, "values", (zod) => {
		const v = zod.def.innerType._zod.values;
		return v ? new Set([...v].filter((x) => x !== void 0)) : void 0;
	});
	inst._zod.parse = (payload, ctx) => {
		const result = def.innerType._zod.run(payload, ctx);
		if (result instanceof Promise) return result.then((result) => handleNonOptionalResult(result, inst));
		return handleNonOptionalResult(result, inst);
	};
});
function handleNonOptionalResult(payload, inst) {
	if (!payload.issues.length && payload.value === void 0) payload.issues.push({
		code: "invalid_type",
		expected: "nonoptional",
		input: payload.value,
		inst
	});
	return payload;
}
function handleCatchResult(payload, result, def, ctx) {
	if (!result.issues.length) {
		payload.value = result.value;
		if (result.memo) payload.memo = true;
		return payload;
	}
	payload.value = def.catchValue({
		...result,
		value: payload.value,
		error: { issues: result.issues.map((iss) => finalizeIssue(iss, ctx, config())) },
		input: payload.value
	});
	return payload;
}
const $ZodCatch = /*@__PURE__*/ $constructor("$ZodCatch", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazyInternal(inst, "optin", (zod) => zod.def.innerType._zod.optin === "defaulted" ? "defaulted" : "optional");
	defineLazyInternal(inst, "optout", (zod) => zod.def.innerType._zod.optout);
	defineLazyInternal(inst, "values", (zod) => zod.def.innerType._zod.values);
	inst._zod.parse = (payload, ctx) => {
		if (ctx.direction === "backward") return def.innerType._zod.run(payload, ctx);
		const result = def.innerType._zod.run({
			value: payload.value,
			issues: []
		}, ctx);
		if (result instanceof Promise) return result.then((result) => handleCatchResult(payload, result, def, ctx));
		return handleCatchResult(payload, result, def, ctx);
	};
});
const $ZodPipe = /*@__PURE__*/ $constructor("$ZodPipe", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazyInternal(inst, "values", (zod) => zod.def.in._zod.values);
	defineLazyInternal(inst, "optin", (zod) => zod.def.in._zod.optin);
	defineLazyInternal(inst, "optout", (zod) => zod.def.out._zod.optout);
	defineLazyInternal(inst, "propValues", (zod) => zod.def.in._zod.propValues);
	inst._zod.parse = (payload, ctx) => {
		if (ctx.direction === "backward") {
			const right = def.out._zod.run(payload, ctx);
			if (right instanceof Promise) return right.then((right) => handlePipeResult(right, def.in, ctx));
			return handlePipeResult(right, def.in, ctx);
		}
		const left = def.in._zod.run(payload, ctx);
		if (left instanceof Promise) return left.then((left) => handlePipeResult(left, def.out, ctx));
		return handlePipeResult(left, def.out, ctx);
	};
});
function handlePipeResult(left, next, ctx) {
	if (left.issues.some((iss) => iss.code !== "unrecognized_keys")) {
		left.aborted = true;
		return left;
	}
	return next._zod.run({
		value: left.value,
		issues: left.issues
	}, ctx);
}
const $ZodReadonly = /*@__PURE__*/ $constructor("$ZodReadonly", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazyInternal(inst, "propValues", (zod) => zod.def.innerType._zod.propValues);
	defineLazyInternal(inst, "values", (zod) => zod.def.innerType._zod.values);
	defineLazyInternal(inst, "optin", (zod) => zod.def.innerType?._zod?.optin);
	defineLazyInternal(inst, "optout", (zod) => zod.def.innerType?._zod?.optout);
	inst._zod.parse = (payload, ctx) => {
		if (ctx.direction === "backward") return def.innerType._zod.run(payload, ctx);
		const result = def.innerType._zod.run(payload, ctx);
		if (result instanceof Promise) return result.then(handleReadonlyResult);
		return handleReadonlyResult(result);
	};
});
function handleReadonlyResult(payload) {
	if (!payload.memo) payload.value = Object.freeze(payload.value);
	return payload;
}
const $ZodLazy = /*@__PURE__*/ $constructor("$ZodLazy", (inst, def) => {
	$ZodType.init(inst, def);
	defineLazy(inst._zod, "innerType", () => {
		const d = def;
		if (!d._cachedInner) d._cachedInner = def.getter();
		return d._cachedInner;
	});
	defineLazyInternal(inst, "pattern", (zod) => zod.innerType?._zod?.pattern);
	defineLazyInternal(inst, "propValues", (zod) => zod.innerType?._zod?.propValues);
	defineLazyInternal(inst, "optin", (zod) => zod.innerType?._zod?.optin ?? void 0);
	defineLazyInternal(inst, "optout", (zod) => zod.innerType?._zod?.optout ?? void 0);
	inst._zod.parse = (payload, ctx) => {
		return inst._zod.innerType._zod.run(payload, ctx);
	};
});
const $ZodCustom = /*@__PURE__*/ $constructor("$ZodCustom", (inst, def) => {
	$ZodCheck.init(inst, def);
	$ZodType.init(inst, def);
	inst._zod.parse = (payload, _) => {
		return payload;
	};
	inst._zod.check = (payload) => {
		const input = payload.value;
		const r = def.fn(input);
		if (r instanceof Promise) return r.then((r) => handleRefineResult(r, payload, input, inst));
		handleRefineResult(r, payload, input, inst);
	};
});
function handleRefineResult(result, payload, input, inst) {
	if (!result) {
		const _iss = {
			code: "custom",
			input,
			inst,
			path: [...inst._zod.def.path ?? []],
			continue: !inst._zod.def.abort
		};
		if (inst._zod.def.params) _iss.params = inst._zod.def.params;
		payload.issues.push(issue(_iss));
	}
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/memoizer.js
var $ZodCyclicError = class extends Error {
	constructor() {
		super(`Cannot parse a reference cycle that closes through a transform`);
		this.name = "ZodCyclicError";
	}
};
/** Keyed off the context object every schema in one parse call already shares. */
const STATE = "~memo";
const NO_ISSUES = [];
function isRef(value) {
	return value !== null && typeof value === "object";
}
function cloneIssues(issues) {
	return issues.map((iss) => iss.path ? {
		...iss,
		path: iss.path.slice()
	} : { ...iss });
}
const recursive = /*@__PURE__*/ new WeakMap();
/** What the walk established, in order of certainty: ordered so the strongest answer among children wins. */
const NONE = 0;
const ASSUMED = 1;
const PROVEN = 2;
/** Whether this schema's subtree contains a cycle, so one parse can re-enter it. */
function isRecursive(inst, stack, resolve) {
	const cached = recursive.get(inst);
	if (cached !== void 0) return cached ? PROVEN : NONE;
	if (stack.has(inst)) return PROVEN;
	stack.add(inst);
	let result = NONE;
	const check = (child) => {
		if (result !== PROVEN && child?._zod) {
			const answer = isRecursive(child, stack, resolve);
			if (answer > result) result = answer;
		}
	};
	const shape = (sh, spread) => {
		let answer = NONE;
		for (const key of Reflect.ownKeys(sh)) {
			const desc = Object.getOwnPropertyDescriptor(sh, key);
			if (spread && !desc.enumerable) continue;
			const child = desc.get ? ASSUMED : desc.value?._zod ? isRecursive(desc.value, stack, resolve) : NONE;
			if (child > answer) answer = child;
		}
		return answer;
	};
	const merge = (answer) => {
		if (answer > result) result = answer;
	};
	const def = inst._zod.def;
	switch (def.type) {
		case "object": {
			const raw = rawShape(def);
			merge(raw ? shape(raw, true) : ASSUMED);
			check(def.catchall);
			break;
		}
		case "array":
			check(def.element);
			break;
		case "tuple":
			for (const el of def.items) check(el);
			check(def.rest);
			break;
		case "record":
		case "map":
			check(def.keyType);
			check(def.valueType);
			break;
		case "set":
			check(def.valueType);
			break;
		case "union":
			for (const el of def.options) check(el);
			break;
		case "intersection":
			check(def.left);
			check(def.right);
			break;
		case "optional":
		case "nullable":
		case "default":
		case "prefault":
		case "catch":
		case "readonly":
		case "nonoptional":
		case "promise":
		case "success":
			check(def.innerType);
			break;
		case "pipe":
			check(def.in);
			check(def.out);
			break;
		case "function":
			check(def.input);
			check(def.output);
			break;
		case "lazy": {
			const inner = def._cachedInner ?? (resolve ? inst._zod.innerType : void 0);
			merge(inner ? isRecursive(inner, stack, false) : ASSUMED);
			break;
		}
		case "template_literal":
		case "string":
		case "number":
		case "int":
		case "boolean":
		case "bigint":
		case "symbol":
		case "undefined":
		case "null":
		case "void":
		case "never":
		case "any":
		case "unknown":
		case "date":
		case "nan":
		case "enum":
		case "literal":
		case "file":
		case "transform":
		case "custom": break;
		default: for (const key in def) {
			const desc = Object.getOwnPropertyDescriptor(def, key);
			if (!desc || desc.get) continue;
			const value = desc.value;
			if (!value || typeof value !== "object") continue;
			if (value._zod) check(value);
			else if (Array.isArray(value)) for (const el of value) check(el);
		}
	}
	stack.delete(inst);
	return settle(inst, result);
}
/** An assumed answer must not outlive the resolution that settles it, so only a certain one is cached. */
function settle(inst, answer) {
	if (answer !== ASSUMED) recursive.set(inst, answer === PROVEN);
	return answer;
}
function bucketFor(state, inst) {
	let bucket = state.buckets.get(inst);
	if (!bucket) {
		bucket = /* @__PURE__ */ new WeakMap();
		state.buckets.set(inst, bucket);
	}
	return bucket;
}
let handoff;
const open = [];
const memo = {
	alloc(_inst, payload, empty) {
		const bucket = handoff;
		if (!bucket) return empty;
		handoff = void 0;
		const entry = {
			value: empty,
			issues: null
		};
		bucket.set(payload.value, entry);
		open.push(entry);
		return empty;
	},
	guard(inst) {
		var _a;
		(_a = inst._zod).deferred ?? (_a.deferred = []);
		inst._zod.deferred.push(() => {
			const base = inst._zod.parse;
			const wrapped = (payload, ctx) => {
				if (ctx.direction !== "backward" && isBackEdge(ctx, payload.value)) throw new $ZodCyclicError();
				return base(payload, ctx);
			};
			inst._zod.parse = wrapped;
			if (inst._zod.run === base) inst._zod.run = wrapped;
		});
	},
	attach(inst) {
		var _a;
		let isRecursiveInst;
		let rechecked = false;
		let lastCtx;
		let lastBucket;
		(_a = inst._zod).deferred ?? (_a.deferred = []);
		inst._zod.deferred.push(() => {
			const base = inst._zod.parse;
			const wrapped = (payload, ctx) => {
				if (isRecursiveInst === void 0) {
					const walked = isRecursive(inst, /* @__PURE__ */ new Set(), false);
					if (walked === NONE) {
						inst._zod.parse = base;
						if (inst._zod.run === wrapped) inst._zod.run = base;
						return base(payload, ctx);
					}
					if (walked === PROVEN || rechecked) isRecursiveInst = true;
					else rechecked = true;
				}
				const input = payload.value;
				if (!isRef(input)) return base(payload, ctx);
				let state = ctx[STATE];
				if (!state) {
					state = {
						buckets: /* @__PURE__ */ new WeakMap(),
						backEdges: void 0
					};
					ctx[STATE] = state;
				}
				let bucket;
				if (lastCtx === ctx) bucket = lastBucket;
				else {
					bucket = bucketFor(state, inst);
					lastCtx = ctx;
					lastBucket = bucket;
				}
				const hit = bucket.get(input);
				if (hit) {
					payload.value = hit.value;
					if (hit.issues) {
						if (hit.issues.length) payload.issues.push(...cloneIssues(hit.issues));
					} else {
						payload.memo = true;
						state.backEdges ?? (state.backEdges = /* @__PURE__ */ new WeakSet());
						state.backEdges.add(hit.value);
					}
					return payload;
				}
				handoff = bucket;
				const depth = open.length;
				const result = base(payload, ctx);
				handoff = void 0;
				const entry = open.length > depth ? open.pop() : void 0;
				if (result instanceof Promise) return result.then((r) => {
					if (entry) entry.issues = r.issues.length ? cloneIssues(r.issues) : NO_ISSUES;
					return r;
				});
				if (entry) entry.issues = result.issues.length ? cloneIssues(result.issues) : NO_ISSUES;
				return result;
			};
			inst._zod.parse = wrapped;
			if (inst._zod.run === base) inst._zod.run = wrapped;
		});
	}
};
/** The memoizer that gives containers cycle support. `zod` installs it by default; `zod/mini` opts in with `config({ memoizer: memoizer() })`. */
function memoizer() {
	return memo;
}
/** Whether this value is a node a back-edge resolved to before it finished. */
function isBackEdge(ctx, value) {
	const backEdges = ctx[STATE]?.backEdges;
	return backEdges !== void 0 && isRef(value) && backEdges.has(value);
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/locales/en.js
const error = () => {
	const Sizable = {
		string: {
			unit: "characters",
			verb: "to have"
		},
		file: {
			unit: "bytes",
			verb: "to have"
		},
		array: {
			unit: "items",
			verb: "to have"
		},
		set: {
			unit: "items",
			verb: "to have"
		},
		map: {
			unit: "entries",
			verb: "to have"
		}
	};
	function getSizing(origin) {
		return Sizable[origin] ?? null;
	}
	const FormatDictionary = {
		regex: "input",
		email: "email address",
		url: "URL",
		emoji: "emoji",
		uuid: "UUID",
		uuidv4: "UUIDv4",
		uuidv6: "UUIDv6",
		nanoid: "nanoid",
		guid: "GUID",
		cuid: "cuid",
		cuid2: "cuid2",
		ulid: "ULID",
		xid: "XID",
		ksuid: "KSUID",
		datetime: "ISO datetime",
		date: "ISO date",
		time: "ISO time",
		duration: "ISO duration",
		ipv4: "IPv4 address",
		ipv6: "IPv6 address",
		mac: "MAC address",
		cidrv4: "IPv4 range",
		cidrv6: "IPv6 range",
		base64: "base64-encoded string",
		base64url: "base64url-encoded string",
		json_string: "JSON string",
		e164: "E.164 number",
		currency_code: "currency code",
		credit_card: "credit card number",
		iban: "IBAN",
		jwt: "JWT",
		template_literal: "input"
	};
	const TypeDictionary = { nan: "NaN" };
	function getTypeName(type, input) {
		if (type === "number" && typeof input === "number" && !Number.isFinite(input)) return String(input);
		return TypeDictionary[type] ?? type;
	}
	return (issue) => {
		switch (issue.code) {
			case "invalid_type": return `Invalid input: expected ${getTypeName(issue.expected)}, received ${getTypeName(parsedType(issue.input), issue.input)}`;
			case "invalid_value":
				if (issue.values.length === 1) return `Invalid input: expected ${stringifyPrimitive(issue.values[0])}`;
				return `Invalid option: expected one of ${joinValues(issue.values, "|")}`;
			case "too_big": {
				const adj = issue.exact ? "exactly " : issue.inclusive ? "<=" : "<";
				const sizing = getSizing(issue.origin);
				if (sizing) return `Too big: expected ${issue.origin ?? "value"} to have ${adj}${issue.maximum.toString()} ${sizing.unit ?? "elements"}`;
				return `Too big: expected ${issue.origin ?? "value"} to be ${adj}${issue.maximum.toString()}`;
			}
			case "too_small": {
				const adj = issue.exact ? "exactly " : issue.inclusive ? ">=" : ">";
				const sizing = getSizing(issue.origin);
				if (sizing) return `Too small: expected ${issue.origin} to have ${adj}${issue.minimum.toString()} ${sizing.unit}`;
				return `Too small: expected ${issue.origin} to be ${adj}${issue.minimum.toString()}`;
			}
			case "invalid_format": {
				const _issue = issue;
				if (_issue.format === "starts_with") return `Invalid string: must start with "${_issue.prefix}"`;
				if (_issue.format === "ends_with") return `Invalid string: must end with "${_issue.suffix}"`;
				if (_issue.format === "includes") return `Invalid string: must include "${_issue.includes}"`;
				if (_issue.format === "regex") return `Invalid string: must match pattern ${_issue.pattern}`;
				return `Invalid ${FormatDictionary[_issue.format] ?? issue.format}`;
			}
			case "not_multiple_of": return `Invalid number: must be a multiple of ${issue.divisor}`;
			case "unrecognized_keys": return `Unrecognized key${issue.keys.length > 1 ? "s" : ""}: ${joinValues(issue.keys, ", ")}`;
			case "invalid_key": return `Invalid key in ${issue.origin}`;
			case "invalid_union":
				if (issue.options && Array.isArray(issue.options) && issue.options.length > 0) return `Invalid discriminator value. Expected ${issue.options.map((o) => `'${o}'`).join(" | ")}`;
				if (issue.inclusive === false) return "Invalid input: more than one option matched";
				return "Invalid input";
			case "invalid_element": return `Invalid value in ${issue.origin}`;
			default: return `Invalid input`;
		}
	};
};
function en_default() {
	return { localeError: error() };
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/registries.js
var _a;
var $ZodRegistry = class {
	constructor() {
		this._map = /* @__PURE__ */ new WeakMap();
		this._idmap = /* @__PURE__ */ new Map();
	}
	add(schema, ..._meta) {
		const meta = _meta[0];
		this._map.set(schema, meta);
		if (meta && typeof meta === "object" && "id" in meta) this._idmap.set(meta.id, schema);
		return this;
	}
	clear() {
		this._map = /* @__PURE__ */ new WeakMap();
		this._idmap = /* @__PURE__ */ new Map();
		return this;
	}
	remove(schema) {
		const meta = this._map.get(schema);
		if (meta && typeof meta === "object" && "id" in meta) this._idmap.delete(meta.id);
		this._map.delete(schema);
		return this;
	}
	get(schema) {
		const p = schema._zod.parent;
		if (p) {
			const pm = { ...this.get(p) ?? {} };
			delete pm.id;
			const f = {
				...pm,
				...this._map.get(schema)
			};
			return Object.keys(f).length ? f : void 0;
		}
		return this._map.get(schema);
	}
	has(schema) {
		return this._map.has(schema);
	}
};
function registry() {
	return new $ZodRegistry();
}
(_a = globalThis).__zod_globalRegistry ?? (_a.__zod_globalRegistry = registry());
const globalRegistry = globalThis.__zod_globalRegistry;
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/api.js
function snapshotChecks(def) {
	if (def.checks) def.checks = [...def.checks];
	return def;
}
// @__NO_SIDE_EFFECTS__
function _string(Class, params) {
	return new Class(snapshotChecks({
		type: "string",
		...normalizeParams(params)
	}));
}
// @__NO_SIDE_EFFECTS__
function _email(Class, params) {
	return new Class({
		type: "string",
		format: "email",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _guid(Class, params) {
	return new Class({
		type: "string",
		format: "guid",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _uuid(Class, params) {
	return new Class({
		type: "string",
		format: "uuid",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _uuidv4(Class, params) {
	return new Class({
		type: "string",
		format: "uuid",
		check: "string_format",
		abort: false,
		version: "v4",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _uuidv6(Class, params) {
	return new Class({
		type: "string",
		format: "uuid",
		check: "string_format",
		abort: false,
		version: "v6",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _uuidv7(Class, params) {
	return new Class({
		type: "string",
		format: "uuid",
		check: "string_format",
		abort: false,
		version: "v7",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _url(Class, params) {
	return new Class({
		type: "string",
		format: "url",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _emoji(Class, params) {
	return new Class({
		type: "string",
		format: "emoji",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _nanoid(Class, params) {
	return new Class({
		type: "string",
		format: "nanoid",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
/**
* @deprecated CUID v1 is deprecated by its authors due to information leakage
* (timestamps embedded in the id). Use {@link _cuid2} instead.
* See https://github.com/paralleldrive/cuid.
*/
// @__NO_SIDE_EFFECTS__
function _cuid(Class, params) {
	return new Class({
		type: "string",
		format: "cuid",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _cuid2(Class, params) {
	return new Class({
		type: "string",
		format: "cuid2",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _ulid(Class, params) {
	return new Class({
		type: "string",
		format: "ulid",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _xid(Class, params) {
	return new Class({
		type: "string",
		format: "xid",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _ksuid(Class, params) {
	return new Class({
		type: "string",
		format: "ksuid",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _ipv4(Class, params) {
	return new Class({
		type: "string",
		format: "ipv4",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _ipv6(Class, params) {
	return new Class({
		type: "string",
		format: "ipv6",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _cidrv4(Class, params) {
	return new Class({
		type: "string",
		format: "cidrv4",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _cidrv6(Class, params) {
	return new Class({
		type: "string",
		format: "cidrv6",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _base64(Class, params) {
	return new Class({
		type: "string",
		format: "base64",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _base64url(Class, params) {
	return new Class({
		type: "string",
		format: "base64url",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _e164(Class, params) {
	return new Class({
		type: "string",
		format: "e164",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _jwt(Class, params) {
	return new Class({
		type: "string",
		format: "jwt",
		check: "string_format",
		abort: false,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _isoDateTime(Class, params) {
	return new Class({
		type: "string",
		format: "datetime",
		check: "string_format",
		offset: false,
		local: false,
		precision: null,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _isoDate(Class, params) {
	return new Class({
		type: "string",
		format: "date",
		check: "string_format",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _isoTime(Class, params) {
	return new Class({
		type: "string",
		format: "time",
		check: "string_format",
		precision: null,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _isoDuration(Class, params) {
	return new Class({
		type: "string",
		format: "duration",
		check: "string_format",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _number(Class, params) {
	return new Class(snapshotChecks({
		type: "number",
		checks: [],
		...normalizeParams(params)
	}));
}
// @__NO_SIDE_EFFECTS__
function _int(Class, params) {
	return new Class({
		type: "number",
		check: "number_format",
		abort: false,
		format: "safeint",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _boolean(Class, params) {
	return new Class({
		type: "boolean",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _any(Class) {
	return new Class({ type: "any" });
}
// @__NO_SIDE_EFFECTS__
function _unknown(Class) {
	return new Class({ type: "unknown" });
}
// @__NO_SIDE_EFFECTS__
function _never(Class, params) {
	return new Class({
		type: "never",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _lt(value, params) {
	return new $ZodCheckLessThan({
		check: "less_than",
		...normalizeParams(params),
		value,
		inclusive: false
	});
}
// @__NO_SIDE_EFFECTS__
function _lte(value, params) {
	return new $ZodCheckLessThan({
		check: "less_than",
		...normalizeParams(params),
		value,
		inclusive: true
	});
}
// @__NO_SIDE_EFFECTS__
function _gt(value, params) {
	return new $ZodCheckGreaterThan({
		check: "greater_than",
		...normalizeParams(params),
		value,
		inclusive: false
	});
}
// @__NO_SIDE_EFFECTS__
function _gte(value, params) {
	return new $ZodCheckGreaterThan({
		check: "greater_than",
		...normalizeParams(params),
		value,
		inclusive: true
	});
}
// @__NO_SIDE_EFFECTS__
function _multipleOf(value, params) {
	return new $ZodCheckMultipleOf({
		check: "multiple_of",
		...normalizeParams(params),
		value
	});
}
// @__NO_SIDE_EFFECTS__
function _maxLength(maximum, params) {
	return new $ZodCheckMaxLength({
		check: "max_length",
		...normalizeParams(params),
		maximum
	});
}
// @__NO_SIDE_EFFECTS__
function _minLength(minimum, params) {
	return new $ZodCheckMinLength({
		check: "min_length",
		...normalizeParams(params),
		minimum
	});
}
// @__NO_SIDE_EFFECTS__
function _length(length, params) {
	return new $ZodCheckLengthEquals({
		check: "length_equals",
		...normalizeParams(params),
		length
	});
}
// @__NO_SIDE_EFFECTS__
function _regex(pattern, params) {
	return new $ZodCheckRegex({
		check: "string_format",
		format: "regex",
		...normalizeParams(params),
		pattern
	});
}
// @__NO_SIDE_EFFECTS__
function _lowercase(params) {
	return new $ZodCheckLowerCase({
		check: "string_format",
		format: "lowercase",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _uppercase(params) {
	return new $ZodCheckUpperCase({
		check: "string_format",
		format: "uppercase",
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _includes(includes, params) {
	return new $ZodCheckIncludes({
		check: "string_format",
		format: "includes",
		...normalizeParams(params),
		includes
	});
}
// @__NO_SIDE_EFFECTS__
function _startsWith(prefix, params) {
	return new $ZodCheckStartsWith({
		check: "string_format",
		format: "starts_with",
		...normalizeParams(params),
		prefix
	});
}
// @__NO_SIDE_EFFECTS__
function _endsWith(suffix, params) {
	return new $ZodCheckEndsWith({
		check: "string_format",
		format: "ends_with",
		...normalizeParams(params),
		suffix
	});
}
// @__NO_SIDE_EFFECTS__
function _overwrite(tx) {
	return new $ZodCheckOverwrite({
		check: "overwrite",
		tx
	});
}
// @__NO_SIDE_EFFECTS__
function _normalize(form) {
	return /* @__PURE__ */ _overwrite((input) => input.normalize(form));
}
// @__NO_SIDE_EFFECTS__
function _trim() {
	return /* @__PURE__ */ _overwrite((input) => input.trim());
}
// @__NO_SIDE_EFFECTS__
function _toLowerCase() {
	return /* @__PURE__ */ _overwrite((input) => input.toLowerCase());
}
// @__NO_SIDE_EFFECTS__
function _toUpperCase() {
	return /* @__PURE__ */ _overwrite((input) => input.toUpperCase());
}
// @__NO_SIDE_EFFECTS__
function _slugify() {
	return /* @__PURE__ */ _overwrite((input) => slugify(input));
}
// @__NO_SIDE_EFFECTS__
function _array(Class, element, params) {
	return new Class({
		type: "array",
		element,
		...normalizeParams(params)
	});
}
// @__NO_SIDE_EFFECTS__
function _refine(Class, fn, _params) {
	return new Class({
		type: "custom",
		check: "custom",
		fn,
		...normalizeParams(_params)
	});
}
// @__NO_SIDE_EFFECTS__
function _superRefine(fn, params) {
	const ch = /* @__PURE__ */ _check((payload) => {
		payload.addIssue = (issue$2) => {
			if (typeof issue$2 === "string") payload.issues.push(issue(issue$2, payload.value, ch._zod.def));
			else {
				const _issue = issue$2;
				if (_issue.fatal) _issue.continue = false;
				_issue.code ?? (_issue.code = "custom");
				if (!("input" in _issue)) _issue.input = payload.value;
				_issue.inst ?? (_issue.inst = ch);
				_issue.continue ?? (_issue.continue = !ch._zod.def.abort);
				payload.issues.push(issue(_issue));
			}
		};
		return fn(payload.value, payload);
	}, params);
	return ch;
}
// @__NO_SIDE_EFFECTS__
function _check(fn, params) {
	const ch = new $ZodCheck({
		check: "custom",
		...normalizeParams(params)
	});
	ch._zod.check = fn;
	return ch;
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/to-json-schema.js
function assignProps(target, ...sources) {
	for (const source of sources) for (const key of Reflect.ownKeys(source)) if (Object.prototype.propertyIsEnumerable.call(source, key)) assignProp(target, key, source[key]);
	return target;
}
function initializeContext(params) {
	let target = params?.target ?? "draft-2020-12";
	if (target === "draft-4") target = "draft-04";
	if (target === "draft-7") target = "draft-07";
	return {
		processors: params.processors ?? {},
		metadataRegistry: params?.metadata ?? globalRegistry,
		target,
		unrepresentable: params?.unrepresentable ?? "throw",
		override: params?.override ?? (() => {}),
		io: params?.io ?? "output",
		counter: 0,
		seen: /* @__PURE__ */ new Map(),
		sharedDefsExtractedFor: void 0,
		sharedEmitDoneFor: void 0,
		cycles: params?.cycles ?? "ref",
		reused: params?.reused ?? "inline",
		intersections: [],
		deferred: [],
		external: params?.external ?? void 0
	};
}
/**
* Applies the `unrepresentable` setting at a site that has no JSON Schema equivalent. Throws
* `message` unless the setting (or the handler's return value) says otherwise. Returns `true` if a
* custom JSON Schema was written into `json`, in which case the caller must not write its own.
*/
function handleUnrepresentable(schema, ctx, json, params, message) {
	const result = typeof ctx.unrepresentable === "function" ? ctx.unrepresentable({
		zodSchema: schema,
		path: params.path,
		message
	}) : ctx.unrepresentable;
	if (result === "any") return false;
	if (result === void 0 || result === "throw") throw new Error(message);
	Object.assign(json, result);
	return true;
}
function processSchema(schema, ctx, _params = {
	path: [],
	schemaPath: []
}) {
	var _a;
	const def = schema._zod.def;
	const seen = ctx.seen.get(schema);
	if (seen) {
		seen.count++;
		if (_params.schemaPath.includes(schema)) seen.cycle = _params.path;
		return seen.schema;
	}
	const result = {
		schema: {},
		count: 1,
		cycle: void 0,
		path: _params.path
	};
	ctx.seen.set(schema, result);
	ctx.sharedDefsExtractedFor = void 0;
	ctx.sharedEmitDoneFor = void 0;
	const overrideSchema = schema._zod.toJSONSchema?.();
	if (overrideSchema) result.schema = overrideSchema;
	else {
		const params = {
			..._params,
			schemaPath: [..._params.schemaPath, schema],
			path: _params.path
		};
		if (schema._zod.processJSONSchema) schema._zod.processJSONSchema(ctx, result.schema, params);
		else {
			const _json = result.schema;
			const processor = ctx.processors[def.type];
			if (!processor) throw new Error(`[toJSONSchema]: Non-representable type encountered: ${def.type}`);
			processor(schema, ctx, _json, params);
		}
		const parent = schema._zod.parent;
		if (parent) {
			if (!result.ref) result.ref = parent;
			processSchema(parent, ctx, params);
			ctx.seen.get(parent).isParent = true;
		}
	}
	const meta = ctx.metadataRegistry.get(schema);
	if (meta) assignProps(result.schema, meta);
	if (ctx.io === "input" && isTransforming(schema)) {
		delete result.schema.examples;
		delete result.schema.default;
	}
	if (ctx.io === "input" && "_prefault" in result.schema) (_a = result.schema).default ?? (_a.default = result.schema._prefault);
	delete result.schema._prefault;
	return ctx.seen.get(schema).schema;
}
function encodeJSONPointerSegment(segment) {
	return segment.replace(/~/g, "~0").replace(/\//g, "~1");
}
function extractDefs(ctx, schema) {
	const root = ctx.seen.get(schema);
	if (!root) throw new Error("Unprocessed schema. This is a bug in Zod.");
	if (ctx.external && ctx.sharedDefsExtractedFor === ctx.external) return;
	const idToSchema = /* @__PURE__ */ new Map();
	for (const entry of ctx.seen.entries()) {
		const id = ctx.metadataRegistry.get(entry[0])?.id;
		if (id) {
			const existing = idToSchema.get(id);
			if (existing && existing !== entry[0]) throw new Error(`Duplicate schema id "${id}" detected during JSON Schema conversion. Two different schemas cannot share the same id when converted together.`);
			idToSchema.set(id, entry[0]);
		}
	}
	const makeURI = (entry) => {
		const defsSegment = ctx.target === "draft-2020-12" ? "$defs" : "definitions";
		if (ctx.external) {
			const externalId = ctx.external.registry.get(entry[0])?.id;
			const uriGenerator = ctx.external.uri ?? ((id) => id);
			if (externalId) return { ref: uriGenerator(externalId) };
			const id = entry[1].defId ?? entry[1].schema.id ?? `schema${ctx.counter++}`;
			entry[1].defId = id;
			return {
				defId: id,
				ref: `${uriGenerator("__shared")}#/${defsSegment}/${encodeJSONPointerSegment(id)}`
			};
		}
		const uriPrefix = `#`;
		const defUriPrefix = `${uriPrefix}/${defsSegment}/`;
		if (entry[1] === root && !entry[1].schema.id) return { ref: uriPrefix };
		const defId = entry[1].schema.id ?? `__schema${ctx.counter++}`;
		return {
			defId,
			ref: defUriPrefix + encodeJSONPointerSegment(defId)
		};
	};
	const extractToDef = (entry) => {
		if (entry[1].schema.$ref) return;
		const seen = entry[1];
		const { ref, defId } = makeURI(entry);
		seen.def = { ...seen.schema };
		if (defId) seen.defId = defId;
		const schema = seen.schema;
		for (const key in schema) delete schema[key];
		schema.$ref = ref;
	};
	if (ctx.cycles === "throw") for (const entry of ctx.seen.entries()) {
		const seen = entry[1];
		if (seen.cycle) throw new Error(`Cycle detected: #/${seen.cycle?.join("/")}/<root>

Set the \`cycles\` parameter to \`"ref"\` to resolve cyclical schemas with defs.`);
	}
	for (const entry of ctx.seen.entries()) {
		const seen = entry[1];
		if (schema === entry[0]) {
			extractToDef(entry);
			continue;
		}
		if (ctx.external) {
			const ext = ctx.external.registry.get(entry[0])?.id;
			if (schema !== entry[0] && ext) {
				extractToDef(entry);
				continue;
			}
		}
		if (ctx.metadataRegistry.get(entry[0])?.id) {
			extractToDef(entry);
			continue;
		}
		if (seen.cycle) {
			extractToDef(entry);
			continue;
		}
		if (seen.count > 1) {
			if (ctx.reused === "ref") extractToDef(entry);
		}
	}
	if (ctx.external) ctx.sharedDefsExtractedFor = ctx.external;
}
/** Rewrites `anyOf: [{type: "a"}, {type: "b"}]` to `type: ["a", "b"]`, which every JSON Schema draft treats as equivalent and most consumers render far better for the nullable case. Only branches that are a bare type assertion qualify — anything carrying a constraint, `$ref`, `const` or metadata is left alone. Runs after `flattenRef`, so a branch an override decorated or `$defs` extraction turned into a `$ref` is no longer bare and correctly stays in `anyOf`. `oneOf` is excluded: `integer` and `number` overlap, so "exactly one" and "at least one" are not the same there. OpenAPI 3.0 is excluded: its `type` must be a single string. */
function compactTypeUnion(schema) {
	const options = schema.anyOf;
	if (!Array.isArray(options) || options.length === 0 || schema.type !== void 0) return;
	const types = [];
	for (const option of options) {
		if (!option || typeof option !== "object") return;
		compactTypeUnion(option);
		const keys = Object.keys(option);
		if (keys.length !== 1 || keys[0] !== "type") return;
		const type = option.type;
		for (const member of Array.isArray(type) ? type : [type]) {
			if (typeof member !== "string") return;
			if (!types.includes(member)) types.push(member);
		}
	}
	delete schema.anyOf;
	schema.type = types.length === 1 ? types[0] : types;
}
/** Keywords `foldIntersection` knows how to combine. Anything else — `$ref`, `patternProperties`,
* an annotation like `description` — makes a member unfoldable, so a constraint this does not
* understand leaves the `allOf` alone instead of being silently dropped or misattributed. */
const FOLDABLE_KEYS = /* @__PURE__ */ new Set([
	"type",
	"properties",
	"required",
	"additionalProperties"
]);
const UNION_KEYS = ["oneOf", "anyOf"];
/** A member's constraint on a key it does not declare itself. A `catchall` states one; `false`, an absent `additionalProperties`, and the empty schema a loose object emits state nothing. */
function undeclaredConstraint(member) {
	const extra = member.additionalProperties;
	if (extra === void 0 || extra === false || typeof extra !== "object" || extra === null) return null;
	return Object.keys(extra).length ? extra : null;
}
/** Combines object members into the single object they describe together, or returns `null` if any of them carries a keyword outside {@link FOLDABLE_KEYS}. */
function foldObjects(members) {
	const objects = [];
	for (const member of members) {
		if (typeof member !== "object" || member.type !== "object") return null;
		for (const key in member) if (!FOLDABLE_KEYS.has(key)) return null;
		objects.push(member);
	}
	const properties = {};
	const required = /* @__PURE__ */ new Set();
	for (const object of objects) {
		for (const key in object.properties) {
			if (Object.prototype.hasOwnProperty.call(properties, key)) continue;
			const parts = [];
			for (const other of objects) {
				const part = other.properties?.[key] ?? undeclaredConstraint(other);
				if (part === null || part === void 0) continue;
				if (!parts.some((seen) => JSON.stringify(seen) === JSON.stringify(part))) parts.push(part);
			}
			assignProp(properties, key, parts.length === 1 ? parts[0] : foldObjects(parts) ?? { allOf: parts });
		}
		for (const key of object.required ?? []) required.add(key);
	}
	const folded = {
		type: "object",
		properties
	};
	if (required.size) folded.required = [...required];
	if (objects.every((object) => object.additionalProperties === false)) folded.additionalProperties = false;
	else {
		const constraints = [];
		for (const object of objects) {
			const constraint = undeclaredConstraint(object);
			if (constraint && !constraints.some((seen) => JSON.stringify(seen) === JSON.stringify(constraint))) constraints.push(constraint);
		}
		if (constraints.length === 1) folded.additionalProperties = constraints[0];
		else if (constraints.length > 1) folded.additionalProperties = { allOf: constraints };
	}
	return folded;
}
/** `additionalProperties` in an `allOf` member sees only that member's own `properties`, so two
* closed object members reject each other's keys and the schema validates nothing. Zod's parser
* pools the key sets instead — `handleIntersectionResults` reports a key as unrecognized only when
* *every* side rejects it — so the emitted schema has to pool them too, and folding the members
* into one object is the encoding that says so on every target.
*
* This runs from `finalize`, after `extractDefs`, which is what keeps it clear of the `$ref`
* machinery: a member extracted into `$defs` is already a `$ref` by now and declines to fold, so it
* keeps its reference and its own closedness rather than being inlined as a stale copy. */
function foldIntersection(json) {
	const allOf = json.allOf;
	if (!Array.isArray(allOf) || allOf.length < 2) return;
	for (const key of FOLDABLE_KEYS) if (key in json) return;
	const unions = allOf.filter((m) => UNION_KEYS.some((k) => Array.isArray(m[k])));
	let folded = null;
	if (!unions.length) folded = foldObjects(allOf);
	else {
		const union = unions[0];
		const keyword = UNION_KEYS.find((k) => Array.isArray(union[k]));
		if (Object.keys(union).length !== 1) return;
		const rest = allOf.filter((m) => m !== union);
		const branches = union[keyword].map((branch) => foldObjects([...rest, branch]));
		if (branches.some((b) => !b)) return;
		folded = { [keyword]: branches };
	}
	if (!folded) return;
	delete json.allOf;
	assignProps(json, folded);
}
function finalize(ctx, schema) {
	const root = ctx.seen.get(schema);
	if (!root) throw new Error("Unprocessed schema. This is a bug in Zod.");
	const flattenRef = (zodSchema) => {
		const seen = ctx.seen.get(zodSchema);
		if (seen.ref === null) return;
		const schema = seen.def ?? seen.schema;
		const _cached = { ...schema };
		const ref = seen.ref;
		seen.ref = null;
		if (ref) {
			flattenRef(ref);
			const refSeen = ctx.seen.get(ref);
			const refSchema = refSeen.schema;
			if (refSchema.$ref && (ctx.target === "draft-07" || ctx.target === "draft-04" || ctx.target === "openapi-3.0")) {
				schema.allOf = schema.allOf ?? [];
				schema.allOf.push(refSchema);
			} else assignProps(schema, refSchema);
			assignProps(schema, _cached);
			if (zodSchema._zod.parent === ref) for (const key in schema) {
				if (key === "$ref" || key === "allOf") continue;
				if (!(key in _cached)) delete schema[key];
			}
			if (refSchema.$ref && refSeen.def) for (const key in schema) {
				if (key === "$ref" || key === "allOf") continue;
				if (key in refSeen.def && JSON.stringify(schema[key]) === JSON.stringify(refSeen.def[key])) delete schema[key];
			}
		}
		const parent = zodSchema._zod.parent;
		if (parent && parent !== ref) {
			flattenRef(parent);
			const parentSeen = ctx.seen.get(parent);
			if (parentSeen?.schema.$ref) {
				schema.$ref = parentSeen.schema.$ref;
				if (parentSeen.def) for (const key in schema) {
					if (key === "$ref" || key === "allOf") continue;
					if (key in parentSeen.def && JSON.stringify(schema[key]) === JSON.stringify(parentSeen.def[key])) delete schema[key];
				}
			}
		}
		ctx.override({
			zodSchema,
			jsonSchema: schema,
			path: seen.path ?? []
		});
	};
	if (!ctx.external || ctx.sharedEmitDoneFor !== ctx.external) {
		for (const entry of [...ctx.seen.entries()].reverse()) flattenRef(entry[0]);
		if (ctx.target !== "openapi-3.0") for (const entry of ctx.seen.entries()) compactTypeUnion(entry[1].def ?? entry[1].schema);
		for (const rewrite of ctx.deferred) rewrite();
		if (ctx.intersections.length) {
			const carriers = /* @__PURE__ */ new Map();
			for (const seen of ctx.seen.values()) for (const json of [seen.schema, seen.def]) {
				const allOf = json?.allOf;
				if (!Array.isArray(allOf)) continue;
				const existing = carriers.get(allOf);
				if (existing) existing.push(json);
				else carriers.set(allOf, [json]);
			}
			for (const allOf of ctx.intersections) for (const json of carriers.get(allOf) ?? []) foldIntersection(json);
		}
	}
	const result = {};
	if (ctx.target === "draft-2020-12") result.$schema = "https://json-schema.org/draft/2020-12/schema";
	else if (ctx.target === "draft-07") result.$schema = "http://json-schema.org/draft-07/schema#";
	else if (ctx.target === "draft-04") result.$schema = "http://json-schema.org/draft-04/schema#";
	else if (ctx.target === "openapi-3.0") {}
	if (ctx.external?.uri) {
		const id = ctx.external.registry.get(schema)?.id;
		if (!id) throw new Error("Schema is missing an `id` property");
		result.$id = ctx.external.uri(id);
	}
	assignProps(result, root.defId ? root.schema : root.def ?? root.schema);
	const rootMetaId = ctx.metadataRegistry.get(schema)?.id;
	if (rootMetaId !== void 0 && result.id === rootMetaId) delete result.id;
	const defs = ctx.external?.defs ?? {};
	if (!ctx.external || ctx.sharedEmitDoneFor !== ctx.external) for (const entry of ctx.seen.entries()) {
		const seen = entry[1];
		if (seen.def && seen.defId) {
			if (seen.def.id === seen.defId) delete seen.def.id;
			assignProp(defs, seen.defId, seen.def);
		}
	}
	if (ctx.external) ctx.sharedEmitDoneFor = ctx.external;
	if (ctx.external) {} else if (Object.keys(defs).length > 0) {
		if (ctx.target === "draft-2020-12") result.$defs = defs;
		else result.definitions = defs;
	}
	try {
		const finalized = JSON.parse(JSON.stringify(result));
		Object.defineProperty(finalized, "~standard", {
			value: {
				...schema["~standard"],
				jsonSchema: {
					input: createStandardJSONSchemaMethod(schema, "input", ctx.processors),
					output: createStandardJSONSchemaMethod(schema, "output", ctx.processors)
				}
			},
			enumerable: false,
			writable: false
		});
		return finalized;
	} catch (_err) {
		throw new Error("Error converting schema to JSON.");
	}
}
function isTransforming(_schema, _ctx) {
	const ctx = _ctx ?? { seen: /* @__PURE__ */ new Set() };
	if (ctx.seen.has(_schema)) return false;
	ctx.seen.add(_schema);
	const def = _schema._zod.def;
	if (def.type === "transform") return true;
	if (def.type === "array") return isTransforming(def.element, ctx);
	if (def.type === "set") return isTransforming(def.valueType, ctx);
	if (def.type === "lazy") return isTransforming(def.getter(), ctx);
	if (def.type === "promise" || def.type === "optional" || def.type === "nonoptional" || def.type === "nullable" || def.type === "readonly" || def.type === "default" || def.type === "prefault" || def.type === "catch") return isTransforming(def.innerType, ctx);
	if (def.type === "intersection") return isTransforming(def.left, ctx) || isTransforming(def.right, ctx);
	if (def.type === "record" || def.type === "map") return isTransforming(def.keyType, ctx) || isTransforming(def.valueType, ctx);
	if (def.type === "pipe") {
		if (_schema._zod.traits.has("$ZodCodec")) return true;
		return isTransforming(def.in, ctx) || isTransforming(def.out, ctx);
	}
	if (def.type === "object") {
		for (const key in def.shape) if (isTransforming(def.shape[key], ctx)) return true;
		return false;
	}
	if (def.type === "union") {
		for (const option of def.options) if (isTransforming(option, ctx)) return true;
		return false;
	}
	if (def.type === "tuple") {
		for (const item of def.items) if (isTransforming(item, ctx)) return true;
		if (def.rest && isTransforming(def.rest, ctx)) return true;
		return false;
	}
	return false;
}
/**
* Creates a toJSONSchema method for a schema instance.
* This encapsulates the logic of initializing context, processing, extracting defs, and finalizing.
*/
const createToJSONSchemaMethod = (schema, processors = {}) => (params) => {
	const ctx = initializeContext({
		...params,
		processors
	});
	processSchema(schema, ctx);
	extractDefs(ctx, schema);
	return finalize(ctx, schema);
};
const createStandardJSONSchemaMethod = (schema, io, processors = {}) => (params) => {
	const { libraryOptions, target } = params ?? {};
	const ctx = initializeContext({
		...libraryOptions ?? {},
		target,
		io,
		processors
	});
	processSchema(schema, ctx);
	extractDefs(ctx, schema);
	return finalize(ctx, schema);
};
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/core/json-schema-processors.js
const narrowMin = (agg, key, value) => {
	if (agg[key] === void 0 || value > agg[key]) agg[key] = value;
};
const narrowMax = (agg, key, value) => {
	if (agg[key] === void 0 || value < agg[key]) agg[key] = value;
};
const narrowBoth = (agg, value) => {
	narrowMin(agg, "minimum", value);
	narrowMax(agg, "maximum", value);
};
const addDivisor = (agg, value) => {
	agg.multipleOf ?? (agg.multipleOf = []);
	if (!agg.multipleOf.includes(value)) agg.multipleOf.push(value);
};
const addPattern = (agg, pattern) => {
	agg.patterns ?? (agg.patterns = /* @__PURE__ */ new Set());
	agg.patterns.add(pattern);
};
const intersectMime = (agg, mime) => {
	agg.mime = agg.mime ? agg.mime.filter((m) => mime.includes(m)) : [...mime];
};
const setFormat = (agg, format) => {
	agg.format = format;
	if (format.includes("int")) agg.isInt = true;
};
const minContributor = (agg, def) => narrowMin(agg, "minimum", def.minimum);
const maxContributor = (agg, def) => narrowMax(agg, "maximum", def.maximum);
const formatContributor = (ranges) => (agg, def) => {
	setFormat(agg, def.format);
	const [minimum, maximum] = ranges[def.format];
	narrowMin(agg, "minimum", minimum);
	narrowMax(agg, "maximum", maximum);
};
const contributors = {
	greater_than: (agg, def) => narrowMin(agg, def.inclusive ? "minimum" : "exclusiveMinimum", def.value),
	less_than: (agg, def) => narrowMax(agg, def.inclusive ? "maximum" : "exclusiveMaximum", def.value),
	multiple_of: (agg, def) => addDivisor(agg, def.value),
	number_format: formatContributor(NUMBER_FORMAT_RANGES),
	bigint_format: formatContributor(BIGINT_FORMAT_RANGES),
	min_length: minContributor,
	max_length: maxContributor,
	length_equals: (agg, def) => narrowBoth(agg, def.length),
	min_size: minContributor,
	max_size: maxContributor,
	size_equals: (agg, def) => narrowBoth(agg, def.size),
	string_format: (agg, def) => {
		setFormat(agg, def.format);
		if (def.pattern) addPattern(agg, def.pattern);
		if (def.format === "base64" || def.format === "base64url") agg.contentEncoding = def.format;
		if (def.local || def.precision === -1) agg.laxFormat = true;
	},
	mime_type: (agg, def) => intersectMime(agg, def.mime)
};
function aggregateChecks(schema) {
	const agg = {};
	const def = schema._zod.def;
	const list = schema._zod.traits.has("$ZodCheck") ? [schema, ...def.checks ?? []] : def.checks ?? [];
	for (const ch of list) contributors[ch._zod.def.check]?.(agg, ch._zod.def);
	const bag = schema._zod.bag;
	if (bag.minimum !== void 0) narrowMin(agg, "minimum", bag.minimum);
	if (bag.exclusiveMinimum !== void 0) narrowMin(agg, "exclusiveMinimum", bag.exclusiveMinimum);
	if (bag.maximum !== void 0) narrowMax(agg, "maximum", bag.maximum);
	if (bag.exclusiveMaximum !== void 0) narrowMax(agg, "exclusiveMaximum", bag.exclusiveMaximum);
	if (bag.multipleOf !== void 0) addDivisor(agg, bag.multipleOf);
	if (bag.format !== void 0) {
		agg.format ?? (agg.format = bag.format);
		if (bag.format.includes("int")) agg.isInt = true;
	}
	if (bag.mime) intersectMime(agg, bag.mime);
	for (const pattern of bag.patterns ?? []) addPattern(agg, pattern);
	return agg;
}
const formatMap = {
	guid: "uuid",
	url: "uri",
	datetime: "date-time",
	json_string: "json-string",
	regex: ""
};
const exactPatterns = /* @__PURE__ */ new Map([[base64Charset, base64], [base64urlCharset, base64url]]);
const exactPattern = (p) => exactPatterns.get(p) ?? p;
const stringProcessor = (schema, ctx, _json, _params) => {
	const json = _json;
	json.type = "string";
	const { minimum, maximum, format, patterns, contentEncoding, laxFormat } = aggregateChecks(schema);
	if (typeof minimum === "number") json.minLength = minimum;
	if (typeof maximum === "number") json.maxLength = maximum;
	if (format) {
		json.format = formatMap[format] ?? format;
		if (json.format === "") delete json.format;
		if (format === "time" || laxFormat) delete json.format;
	}
	if (contentEncoding) json.contentEncoding = contentEncoding;
	if (patterns && patterns.size > 0) {
		const patternList = [...patterns].map(exactPattern);
		if (patternList.length === 1) json.pattern = patternList[0].source;
		else if (patternList.length > 1) json.allOf = [...patternList.map((regex) => ({
			...ctx.target === "draft-07" || ctx.target === "draft-04" || ctx.target === "openapi-3.0" ? { type: "string" } : {},
			pattern: regex.source
		}))];
	}
};
const numberProcessor = (schema, ctx, _json, params) => {
	const json = _json;
	const { minimum, maximum, multipleOf, exclusiveMaximum, exclusiveMinimum, isInt } = aggregateChecks(schema);
	json.type = isInt ? "integer" : "number";
	const exMin = typeof exclusiveMinimum === "number" && exclusiveMinimum >= (minimum ?? Number.NEGATIVE_INFINITY);
	const exMax = typeof exclusiveMaximum === "number" && exclusiveMaximum <= (maximum ?? Number.POSITIVE_INFINITY);
	const legacy = ctx.target === "draft-04" || ctx.target === "openapi-3.0";
	if (exMin) {
		if (legacy) {
			json.minimum = exclusiveMinimum;
			json.exclusiveMinimum = true;
		} else json.exclusiveMinimum = exclusiveMinimum;
	} else if (typeof minimum === "number") json.minimum = minimum;
	if (exMax) {
		if (legacy) {
			json.maximum = exclusiveMaximum;
			json.exclusiveMaximum = true;
		} else json.exclusiveMaximum = exclusiveMaximum;
	} else if (typeof maximum === "number") json.maximum = maximum;
	if (multipleOf) {
		const divisors = /* @__PURE__ */ new Set();
		for (const divisor of multipleOf) if (Number.isFinite(divisor) && divisor !== 0) divisors.add(Math.abs(divisor));
		else handleUnrepresentable(schema, ctx, json, params, `A multipleOf divisor of ${divisor} cannot be represented in JSON Schema`);
		const [first, ...rest] = divisors;
		if (first !== void 0) json.multipleOf = first;
		if (rest.length) json.allOf = [...json.allOf ?? [], ...rest.map((m) => ({ multipleOf: m }))];
	}
};
const booleanProcessor = (_schema, _ctx, json, _params) => {
	json.type = "boolean";
};
const bigintProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "BigInt cannot be represented in JSON Schema");
};
const symbolProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Symbols cannot be represented in JSON Schema");
};
const nullProcessor = (_schema, ctx, json, _params) => {
	if (ctx.target === "openapi-3.0") {
		json.type = "string";
		json.nullable = true;
		json.enum = [null];
	} else json.type = "null";
};
const undefinedProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Undefined cannot be represented in JSON Schema");
};
const voidProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Void cannot be represented in JSON Schema");
};
const neverProcessor = (_schema, _ctx, json, _params) => {
	json.not = {};
};
const anyProcessor = (_schema, _ctx, _json, _params) => {};
const unknownProcessor = (_schema, _ctx, _json, _params) => {};
const dateProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Date cannot be represented in JSON Schema");
};
const enumProcessor = (schema, _ctx, json, _params) => {
	const def = schema._zod.def;
	const values = getEnumValues$1(def.entries);
	if (values.length === 0) {
		json.not = {};
		return;
	}
	if (values.every((v) => typeof v === "number")) json.type = "number";
	if (values.every((v) => typeof v === "string")) json.type = "string";
	json.enum = values;
};
const literalProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	if (def.values.length === 0) {
		json.not = {};
		return;
	}
	const vals = [];
	for (const val of def.values) if (val === void 0) {
		if (handleUnrepresentable(schema, ctx, json, params, "Literal `undefined` cannot be represented in JSON Schema")) return;
	} else if (typeof val === "bigint") {
		if (handleUnrepresentable(schema, ctx, json, params, "BigInt literals cannot be represented in JSON Schema")) return;
		vals.push(Number(val));
	} else vals.push(val);
	if (vals.length === 0) {} else if (vals.length === 1) {
		const val = vals[0];
		json.type = val === null ? "null" : typeof val;
		if (ctx.target === "draft-04" || ctx.target === "openapi-3.0") json.enum = [val];
		else json.const = val;
	} else {
		if (vals.every((v) => typeof v === "number")) json.type = "number";
		if (vals.every((v) => typeof v === "string")) json.type = "string";
		if (vals.every((v) => typeof v === "boolean")) json.type = "boolean";
		if (vals.every((v) => v === null)) json.type = "null";
		json.enum = vals;
	}
};
const nanProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "NaN cannot be represented in JSON Schema");
};
const templateLiteralProcessor = (schema, _ctx, json, _params) => {
	const _json = json;
	const pattern = schema._zod.pattern;
	if (!pattern) throw new Error("Pattern not found in template literal");
	_json.type = "string";
	_json.pattern = pattern.source;
};
const fileProcessor = (schema, _ctx, json, _params) => {
	const _json = json;
	_json.type = "string";
	_json.format = "binary";
	_json.contentEncoding = "binary";
	const { minimum, maximum, mime } = aggregateChecks(schema);
	if (minimum !== void 0) _json.minLength = minimum;
	if (maximum !== void 0) _json.maxLength = maximum;
	if (!mime) return;
	if (mime.length === 0) _json.not = {};
	else if (mime.length === 1) _json.contentMediaType = mime[0];
	else _json.anyOf = mime.map((m) => ({ contentMediaType: m }));
};
const successProcessor = (_schema, _ctx, json, _params) => {
	json.type = "boolean";
};
const customProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Custom types cannot be represented in JSON Schema");
};
const functionProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Function types cannot be represented in JSON Schema");
};
const transformProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Transforms cannot be represented in JSON Schema");
};
const mapProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Map cannot be represented in JSON Schema");
};
const setProcessor = (schema, ctx, json, params) => {
	handleUnrepresentable(schema, ctx, json, params, "Set cannot be represented in JSON Schema");
};
const arrayProcessor = (schema, ctx, _json, params) => {
	const json = _json;
	const def = schema._zod.def;
	const { minimum, maximum } = aggregateChecks(schema);
	if (typeof minimum === "number") json.minItems = minimum;
	if (typeof maximum === "number") json.maxItems = maximum;
	json.type = "array";
	json.items = processSchema(def.element, ctx, {
		...params,
		path: [...params.path, "items"]
	});
};
function inputOptin(schema) {
	const def = schema._zod.def;
	if (def.type === "pipe" && def.in._zod.traits.has("$ZodTransform")) return inputOptin(def.out);
	if (def.type === "catch") return inputOptin(def.innerType);
	return schema._zod.optin;
}
const objectProcessor = (schema, ctx, _json, params) => {
	const json = _json;
	const def = schema._zod.def;
	const shape = def.shape;
	if (Object.getOwnPropertySymbols(shape).length && handleUnrepresentable(schema, ctx, json, params, "Symbol keys cannot be represented in JSON Schema")) return;
	json.type = "object";
	json.properties = {};
	for (const key in shape) assignProp(json.properties, key, processSchema(shape[key], ctx, {
		...params,
		path: [
			...params.path,
			"properties",
			key
		]
	}));
	const requiredKeys = [];
	for (const key of Object.keys(shape)) {
		const field = def.shape[key];
		if (ctx.io === "input" ? inputOptin(field) === void 0 : field._zod.optout === void 0) requiredKeys.push(key);
	}
	if (requiredKeys.length > 0) json.required = requiredKeys;
	if (def.catchall?._zod.def.type === "never") json.additionalProperties = false;
	else if (!def.catchall) {
		if (ctx.io === "output") json.additionalProperties = false;
	} else if (def.catchall) json.additionalProperties = processSchema(def.catchall, ctx, {
		...params,
		path: [...params.path, "additionalProperties"]
	});
};
const unionProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	const isExclusive = def.inclusive === false;
	const options = def.options.map((x, i) => processSchema(x, ctx, {
		...params,
		path: [
			...params.path,
			isExclusive ? "oneOf" : "anyOf",
			i
		]
	}));
	if (isExclusive) json.oneOf = options;
	else json.anyOf = options;
};
const intersectionProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	const a = processSchema(def.left, ctx, {
		...params,
		path: [
			...params.path,
			"allOf",
			0
		]
	});
	const b = processSchema(def.right, ctx, {
		...params,
		path: [
			...params.path,
			"allOf",
			1
		]
	});
	const isSimpleIntersection = (val) => "allOf" in val && Object.keys(val).length === 1;
	const allOf = [...isSimpleIntersection(a) ? a.allOf : [a], ...isSimpleIntersection(b) ? b.allOf : [b]];
	json.allOf = allOf;
	ctx.intersections.push(allOf);
};
const tupleProcessor = (schema, ctx, _json, params) => {
	const json = _json;
	const def = schema._zod.def;
	json.type = "array";
	const prefixPath = ctx.target === "draft-2020-12" ? "prefixItems" : "items";
	const restPath = ctx.target === "draft-2020-12" ? "items" : ctx.target === "openapi-3.0" ? "items" : "additionalItems";
	const prefixItems = def.items.map((x, i) => processSchema(x, ctx, {
		...params,
		path: [
			...params.path,
			prefixPath,
			i
		]
	}));
	const rest = def.rest ? processSchema(def.rest, ctx, {
		...params,
		path: [
			...params.path,
			restPath,
			...ctx.target === "openapi-3.0" ? [def.items.length] : []
		]
	}) : null;
	let minItems = def.items.length;
	while (minItems > 0) {
		const item = def.items[minItems - 1];
		if (!(ctx.io === "input" ? inputOptin(item) !== void 0 : item._zod.optout === "optional")) break;
		minItems--;
	}
	const maxItems = def.items.length;
	const isClosed = !def.rest;
	if (ctx.target === "draft-2020-12") {
		json.prefixItems = prefixItems;
		if (isClosed) json.items = false;
		else if (rest) json.items = rest;
		if (minItems > 0) json.minItems = minItems;
		if (isClosed) json.maxItems = maxItems;
	} else if (ctx.target === "openapi-3.0") {
		json.items = { anyOf: prefixItems };
		if (rest) json.items.anyOf.push(rest);
		if (minItems > 0) json.minItems = minItems;
		if (isClosed) json.maxItems = maxItems;
	} else {
		json.items = prefixItems;
		if (isClosed) json.additionalItems = false;
		else if (rest) json.additionalItems = rest;
		if (minItems > 0) json.minItems = minItems;
		if (isClosed) json.maxItems = maxItems;
	}
	const { minimum, maximum } = aggregateChecks(schema);
	if (typeof minimum === "number") json.minItems = minimum;
	if (typeof maximum === "number") json.maxItems = maximum;
};
/** JSON object keys are always strings, so a numeric record key schema is re-expressed over the
* numeric-string form the record parser matches. Deferred to `finalize`, after the flatten: a key
* behind a wrapper only carries its own `type` before then, and a union key only has its branches.
*
* A numeric bound cannot apply to a property name, so `minimum` and its siblings are dropped rather
* than carried over: keeping them beside `type: "string"` reproduces the match-nothing schema this
* exists to fix. A key that carries one therefore emits wider than the record parses — `z.record(z.number().min(5), V)`
* accepts `"3"` — which is the deliberate trade, since throwing on it would reject an ordinary schema
* outright. */
function stringifyKeyNames(bySchema, json, visited) {
	if (json.$ref) {
		if (visited.has(json)) return json;
		visited.add(json);
		const def = bySchema.get(json)?.def;
		if (!def) return json;
		const inlined = stringifyKeyNames(bySchema, def, visited);
		return inlined === def ? json : inlined;
	}
	for (const keyword of ["anyOf", "oneOf"]) {
		const branches = json[keyword];
		if (!Array.isArray(branches)) continue;
		const mapped = branches.map((branch) => stringifyKeyNames(bySchema, branch, visited));
		if (mapped.some((branch, i) => branch !== branches[i])) json = {
			...json,
			[keyword]: mapped
		};
	}
	const types = Array.isArray(json.type) ? json.type : [json.type];
	const numericType = !types.includes("string") && types.some((t) => t === "number" || t === "integer");
	const values = json.enum ?? (json.const !== void 0 ? [json.const] : void 0);
	if (!numericType && !values?.some((v) => typeof v === "number")) return json;
	const { minimum, maximum, exclusiveMinimum, exclusiveMaximum, multipleOf, format, id, ...rest } = json;
	if (rest.enum) rest.enum = rest.enum.map((v) => typeof v === "number" ? String(v) : v);
	else if (typeof rest.const === "number") rest.const = String(rest.const);
	if (!numericType) return rest;
	rest.type = "string";
	if (!values) rest.pattern = (types.includes("number") ? number$2 : integer).source;
	return rest;
}
/** Every record of one conversion, so the carriers are found in a single pass rather than once per record. */
const pendingRecords = /* @__PURE__ */ new WeakMap();
function rewriteKeyNames(ctx) {
	const bySchema = /* @__PURE__ */ new Map();
	for (const entry of ctx.seen.values()) if (entry.def && !bySchema.has(entry.schema)) bySchema.set(entry.schema, entry);
	const rewrites = /* @__PURE__ */ new Map();
	for (const record of pendingRecords.get(ctx) ?? []) {
		const seen = ctx.seen.get(record);
		const names = (seen?.def ?? seen?.schema)?.propertyNames;
		if (!names || names === true || rewrites.has(names)) continue;
		const rewritten = stringifyKeyNames(bySchema, names, /* @__PURE__ */ new Set());
		if (rewritten !== names) rewrites.set(names, rewritten);
	}
	if (!rewrites.size) return;
	for (const entry of ctx.seen.values()) for (const carrier of [entry.schema, entry.def]) {
		const rewritten = carrier && rewrites.get(carrier.propertyNames);
		if (rewritten) carrier.propertyNames = rewritten;
	}
}
const recordProcessor = (schema, ctx, _json, params) => {
	const json = _json;
	const def = schema._zod.def;
	json.type = "object";
	const keyType = def.keyType;
	const patterns = aggregateChecks(keyType).patterns;
	if (def.mode === "loose" && patterns && patterns.size > 0) {
		const valueSchema = processSchema(def.valueType, ctx, {
			...params,
			path: [
				...params.path,
				"patternProperties",
				"*"
			]
		});
		json.patternProperties = {};
		for (const pattern of patterns) assignProp(json.patternProperties, exactPattern(pattern).source, valueSchema);
	} else {
		if (ctx.target === "draft-07" || ctx.target === "draft-2020-12") {
			json.propertyNames = processSchema(def.keyType, ctx, {
				...params,
				path: [...params.path, "propertyNames"]
			});
			let pending = pendingRecords.get(ctx);
			if (!pending) {
				pending = [];
				pendingRecords.set(ctx, pending);
				ctx.deferred.push(() => rewriteKeyNames(ctx));
			}
			pending.push(schema);
		}
		json.additionalProperties = processSchema(def.valueType, ctx, {
			...params,
			path: [...params.path, "additionalProperties"]
		});
	}
	const keyValues = keyType._zod.values;
	const omittableOnInput = ctx.io === "input" && inputOptin(def.valueType) !== void 0;
	if (keyValues && !def.partial && !omittableOnInput) {
		const validKeyValues = [...keyValues].filter((v) => typeof v === "string" || typeof v === "number");
		if (validKeyValues.length > 0) json.required = validKeyValues.map(String);
	}
};
const nullableProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	const inner = processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	if (ctx.target === "openapi-3.0") {
		seen.ref = def.innerType;
		json.nullable = true;
	} else json.anyOf = [inner, { type: "null" }];
};
const nonoptionalProcessor = (schema, ctx, _json, params) => {
	const def = schema._zod.def;
	processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = def.innerType;
};
/** Round-trips a default value through JSON so the emitted schema is guaranteed to be valid JSON.
* A BigInt has no reliable encoding, so it goes through `unrepresentable` like any other
* unrepresentable value. Returns a sentinel when the caller must not write a default of its own. */
const UNREPRESENTABLE_DEFAULT = Symbol();
function serializeDefaultValue(value, schema, ctx, json, params) {
	let unrepresentable = false;
	const serialized = JSON.stringify(value, (_, val) => {
		if (typeof val !== "bigint") return val;
		unrepresentable = true;
		return null;
	});
	if (!unrepresentable) return JSON.parse(serialized);
	handleUnrepresentable(schema, ctx, json, params, "BigInt defaults cannot be represented in JSON Schema");
	return UNREPRESENTABLE_DEFAULT;
}
const defaultProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = def.innerType;
	const value = serializeDefaultValue(def.defaultValue, schema, ctx, json, params);
	if (value !== UNREPRESENTABLE_DEFAULT) json.default = value;
};
const prefaultProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = def.innerType;
	if (ctx.io !== "input") return;
	const value = serializeDefaultValue(def.defaultValue, schema, ctx, json, params);
	if (value !== UNREPRESENTABLE_DEFAULT) json._prefault = value;
};
const catchProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = def.innerType;
	let catchValue;
	try {
		catchValue = def.catchValue(void 0);
	} catch {
		handleUnrepresentable(schema, ctx, json, params, "Dynamic catch values are not supported in JSON Schema");
		return;
	}
	json.default = catchValue;
};
const pipeProcessor = (schema, ctx, _json, params) => {
	const def = schema._zod.def;
	const inIsTransform = def.in._zod.traits.has("$ZodTransform");
	const innerType = ctx.io === "input" ? inIsTransform ? def.out : def.in : def.out;
	processSchema(innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = innerType;
};
const readonlyProcessor = (schema, ctx, json, params) => {
	const def = schema._zod.def;
	processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = def.innerType;
	json.readOnly = true;
};
const promiseProcessor = (schema, ctx, _json, params) => {
	const def = schema._zod.def;
	processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = def.innerType;
};
const optionalProcessor = (schema, ctx, _json, params) => {
	const def = schema._zod.def;
	processSchema(def.innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = def.innerType;
};
const lazyProcessor = (schema, ctx, _json, params) => {
	const innerType = schema._zod.innerType;
	processSchema(innerType, ctx, params);
	const seen = ctx.seen.get(schema);
	seen.ref = innerType;
};
const allProcessors = {
	string: stringProcessor,
	number: numberProcessor,
	boolean: booleanProcessor,
	bigint: bigintProcessor,
	symbol: symbolProcessor,
	null: nullProcessor,
	undefined: undefinedProcessor,
	void: voidProcessor,
	never: neverProcessor,
	any: anyProcessor,
	unknown: unknownProcessor,
	date: dateProcessor,
	enum: enumProcessor,
	literal: literalProcessor,
	nan: nanProcessor,
	template_literal: templateLiteralProcessor,
	file: fileProcessor,
	success: successProcessor,
	custom: customProcessor,
	function: functionProcessor,
	transform: transformProcessor,
	map: mapProcessor,
	set: setProcessor,
	array: arrayProcessor,
	object: objectProcessor,
	union: unionProcessor,
	intersection: intersectionProcessor,
	tuple: tupleProcessor,
	record: recordProcessor,
	nullable: nullableProcessor,
	nonoptional: nonoptionalProcessor,
	default: defaultProcessor,
	prefault: prefaultProcessor,
	catch: catchProcessor,
	pipe: pipeProcessor,
	readonly: readonlyProcessor,
	promise: promiseProcessor,
	optional: optionalProcessor,
	lazy: lazyProcessor
};
function toJSONSchema(input, params) {
	if ("_idmap" in input) {
		const registry = input;
		const ctx = initializeContext({
			...params,
			processors: allProcessors
		});
		const defs = {};
		for (const entry of registry._idmap.entries()) {
			const [_, schema] = entry;
			processSchema(schema, ctx);
		}
		const schemas = {};
		ctx.external = {
			registry,
			uri: params?.uri,
			defs
		};
		for (const entry of registry._idmap.entries()) {
			const [key, schema] = entry;
			extractDefs(ctx, schema);
			assignProp(schemas, key, finalize(ctx, schema));
		}
		if (Object.keys(defs).length > 0) schemas.__shared = { [ctx.target === "draft-2020-12" ? "$defs" : "definitions"]: defs };
		return { schemas };
	}
	const ctx = initializeContext({
		...params,
		processors: allProcessors
	});
	processSchema(input, ctx);
	extractDefs(ctx, input);
	return finalize(ctx, input);
}
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/classic/errors.js
const _installedErrorProtos = /* @__PURE__ */ new WeakSet([Object.prototype, Error.prototype]);
function _lazyMethod(proto, key, make) {
	Object.defineProperty(proto, key, {
		configurable: true,
		enumerable: false,
		get() {
			const value = make(this);
			Object.defineProperty(this, key, {
				value,
				configurable: true,
				writable: true
			});
			return value;
		},
		set(value) {
			Object.defineProperty(this, key, {
				value,
				configurable: true,
				writable: true
			});
		}
	});
}
const initializer = (inst, issues) => {
	$ZodError.init(inst, issues);
	inst.name = "ZodError";
	const proto = Object.getPrototypeOf(inst);
	if (_installedErrorProtos.has(proto)) return;
	_installedErrorProtos.add(proto);
	_lazyMethod(proto, "format", (self) => (mapper) => formatError(self, mapper));
	_lazyMethod(proto, "flatten", (self) => (mapper) => flattenError(self, mapper));
	_lazyMethod(proto, "addIssue", (self) => (issue) => {
		self.issues.push(issue);
		self.message = JSON.stringify(self.issues, jsonStringifyReplacer, 2);
	});
	_lazyMethod(proto, "addIssues", (self) => (issues) => {
		self.issues.push(...issues);
		self.message = JSON.stringify(self.issues, jsonStringifyReplacer, 2);
	});
	Object.defineProperty(proto, "isEmpty", {
		configurable: true,
		enumerable: false,
		get() {
			return this.issues.length === 0;
		}
	});
};
const ZodRealError = /*@__PURE__*/ $constructor("ZodError", initializer, void 0, { Parent: Error });
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/classic/parse.js
const parse$1 = /* @__PURE__ */ _parse(ZodRealError);
const parseAsync = /* @__PURE__ */ _parseAsync(ZodRealError);
const safeParse = /* @__PURE__ */ _safeParse(ZodRealError);
const safeParseAsync = /* @__PURE__ */ _safeParseAsync(ZodRealError);
const encode = /* @__PURE__ */ _encode(ZodRealError);
const decode = /* @__PURE__ */ _decode(ZodRealError);
const encodeAsync = /* @__PURE__ */ _encodeAsync(ZodRealError);
const decodeAsync = /* @__PURE__ */ _decodeAsync(ZodRealError);
const safeEncode = /* @__PURE__ */ _safeEncode(ZodRealError);
const safeDecode = /* @__PURE__ */ _safeDecode(ZodRealError);
const safeEncodeAsync = /* @__PURE__ */ _safeEncodeAsync(ZodRealError);
const safeDecodeAsync = /* @__PURE__ */ _safeDecodeAsync(ZodRealError);
//#endregion
//#region ../../node_modules/.pnpm/zod@4.6.7/node_modules/zod/v4/classic/schemas.js
function _ensureDefaultLocale() {
	if (!globalConfig.localeError) config(en_default());
}
function _ensureDefaultMemoizer() {
	if (!globalConfig.memoizer) config({ memoizer: memoizer() });
}
const ZodType = /*@__PURE__*/ $constructor("ZodType", (inst, def) => {
	_ensureDefaultLocale();
	$ZodType.init(inst, def);
	inst.def = def;
	inst.type = def.type;
	return inst;
}, {
	check(...chks) {
		const def = this.def;
		return this.clone(mergeDefs(def, { checks: [...def.checks ?? [], ...chks.map((ch) => typeof ch === "function" ? { _zod: {
			check: ch,
			def: { check: "custom" },
			onattach: []
		} } : ch)] }), { parent: true });
	},
	with(...chks) {
		return this.check(...chks);
	},
	clone(def, params) {
		return clone(this, def, params);
	},
	brand() {
		return this;
	},
	register(reg, meta) {
		reg.add(this, meta);
		return this;
	},
	refine(check, params) {
		return this.check(refine(check, params));
	},
	superRefine(refinement, params) {
		return this.check(superRefine(refinement, params));
	},
	overwrite(fn) {
		return this.check(/* @__PURE__ */ _overwrite(fn));
	},
	optional() {
		return optional(this);
	},
	exactOptional() {
		return exactOptional(this);
	},
	nullable() {
		return nullable(this);
	},
	nullish() {
		return optional(nullable(this));
	},
	nonoptional(params) {
		return nonoptional(this, params);
	},
	array() {
		return array$1(this);
	},
	or(arg) {
		return union([this, arg]);
	},
	and(arg) {
		return intersection(this, arg);
	},
	transform(tx) {
		return pipe(this, transform(tx));
	},
	default(d) {
		return _default(this, d);
	},
	prefault(d) {
		return prefault(this, d);
	},
	catch(params) {
		return _catch(this, params);
	},
	pipe(target) {
		return pipe(this, target);
	},
	readonly() {
		return readonly(this);
	},
	describe(description) {
		const cl = this.clone();
		globalRegistry.add(cl, { description });
		return cl;
	},
	meta(...args) {
		if (args.length === 0) return globalRegistry.get(this);
		const cl = this.clone();
		globalRegistry.add(cl, args[0]);
		return cl;
	},
	isOptional() {
		return this.safeParse(void 0).success;
	},
	isNullable() {
		return this.safeParse(null).success;
	},
	apply(fn, ...args) {
		return args.length === 0 ? fn(this) : fn(this, ...args);
	},
	get "~standard"() {
		return hide(this, "~standard", {
			...standardProps(this),
			jsonSchema: {
				input: createStandardJSONSchemaMethod(this, "input"),
				output: createStandardJSONSchemaMethod(this, "output")
			}
		});
	},
	set "~standard"(value) {
		own(this, "~standard", value);
	},
	parse: function _parse(data, params) {
		return parse$1(this, data, params, { callee: _parse });
	},
	parseAsync: async function _parseAsync(data, params) {
		return await parseAsync(this, data, params, { callee: _parseAsync });
	},
	safeParse(data, params) {
		return safeParse(this, data, params);
	},
	async safeParseAsync(data, params) {
		return safeParseAsync(this, data, params);
	},
	get spa() {
		return this?.safeParseAsync;
	},
	set spa(value) {
		own(this, "spa", value);
	},
	validate(data, params) {
		return validate(this, data, params);
	},
	validateAsync(data, params) {
		return validateAsync$1(this, data, params);
	},
	encode: function _encode(data, params) {
		return encode(this, data, params, { callee: _encode });
	},
	decode: function _decode(data, params) {
		return decode(this, data, params, { callee: _decode });
	},
	encodeAsync: async function _encodeAsync(data, params) {
		return await encodeAsync(this, data, params, { callee: _encodeAsync });
	},
	decodeAsync: async function _decodeAsync(data, params) {
		return await decodeAsync(this, data, params, { callee: _decodeAsync });
	},
	safeEncode(data, params) {
		return safeEncode(this, data, params);
	},
	safeDecode(data, params) {
		return safeDecode(this, data, params);
	},
	async safeEncodeAsync(data, params) {
		return safeEncodeAsync(this, data, params);
	},
	async safeDecodeAsync(data, params) {
		return safeDecodeAsync(this, data, params);
	},
	toJSONSchema(params) {
		return createToJSONSchemaMethod(this, {})(params);
	},
	get description() {
		return globalRegistry.get(this)?.description;
	},
	get _def() {
		return this._zod.def;
	}
});
/** @internal */
const _ZodString = /*@__PURE__*/ $constructor("_ZodString", (inst, def) => {
	$ZodString.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => stringProcessor(inst, ctx, json, params);
}, /*@__PURE__*/ derived({
	format: (inst) => aggregateChecks(inst).format ?? null,
	minLength: (inst) => aggregateChecks(inst).minimum ?? null,
	maxLength: (inst) => aggregateChecks(inst).maximum ?? null
}, {
	regex(...args) {
		return this.check(/* @__PURE__ */ _regex(...args));
	},
	includes(...args) {
		return this.check(/* @__PURE__ */ _includes(...args));
	},
	startsWith(...args) {
		return this.check(/* @__PURE__ */ _startsWith(...args));
	},
	endsWith(...args) {
		return this.check(/* @__PURE__ */ _endsWith(...args));
	},
	min(...args) {
		return this.check(/* @__PURE__ */ _minLength(...args));
	},
	max(...args) {
		return this.check(/* @__PURE__ */ _maxLength(...args));
	},
	length(...args) {
		return this.check(/* @__PURE__ */ _length(...args));
	},
	nonempty(...args) {
		return this.check(/* @__PURE__ */ _minLength(1, ...args));
	},
	lowercase(params) {
		return this.check(/* @__PURE__ */ _lowercase(params));
	},
	uppercase(params) {
		return this.check(/* @__PURE__ */ _uppercase(params));
	},
	trim() {
		return this.check(/* @__PURE__ */ _trim());
	},
	normalize(...args) {
		return this.check(/* @__PURE__ */ _normalize(...args));
	},
	toLowerCase() {
		return this.check(/* @__PURE__ */ _toLowerCase());
	},
	toUpperCase() {
		return this.check(/* @__PURE__ */ _toUpperCase());
	},
	slugify() {
		return this.check(/* @__PURE__ */ _slugify());
	}
}));
const ZodString = /*@__PURE__*/ $constructor("ZodString", (inst, def) => {
	$ZodString.init(inst, def);
	_ZodString.init(inst, def);
}, {
	email(params) {
		return this.check(/* @__PURE__ */ _email(ZodEmail, params));
	},
	url(params) {
		return this.check(/* @__PURE__ */ _url(ZodURL, params));
	},
	jwt(params) {
		return this.check(/* @__PURE__ */ _jwt(ZodJWT, params));
	},
	emoji(params) {
		return this.check(/* @__PURE__ */ _emoji(ZodEmoji, params));
	},
	guid(params) {
		return this.check(/* @__PURE__ */ _guid(ZodGUID, params));
	},
	uuid(params) {
		return this.check(/* @__PURE__ */ _uuid(ZodUUID, params));
	},
	uuidv4(params) {
		return this.check(/* @__PURE__ */ _uuidv4(ZodUUID, params));
	},
	uuidv6(params) {
		return this.check(/* @__PURE__ */ _uuidv6(ZodUUID, params));
	},
	uuidv7(params) {
		return this.check(/* @__PURE__ */ _uuidv7(ZodUUID, params));
	},
	nanoid(params) {
		return this.check(/* @__PURE__ */ _nanoid(ZodNanoID, params));
	},
	cuid(params) {
		return this.check(/* @__PURE__ */ _cuid(ZodCUID, params));
	},
	cuid2(params) {
		return this.check(/* @__PURE__ */ _cuid2(ZodCUID2, params));
	},
	ulid(params) {
		return this.check(/* @__PURE__ */ _ulid(ZodULID, params));
	},
	base64(params) {
		return this.check(/* @__PURE__ */ _base64(ZodBase64, params));
	},
	base64url(params) {
		return this.check(/* @__PURE__ */ _base64url(ZodBase64URL, params));
	},
	xid(params) {
		return this.check(/* @__PURE__ */ _xid(ZodXID, params));
	},
	ksuid(params) {
		return this.check(/* @__PURE__ */ _ksuid(ZodKSUID, params));
	},
	ipv4(params) {
		return this.check(/* @__PURE__ */ _ipv4(ZodIPv4, params));
	},
	ipv6(params) {
		return this.check(/* @__PURE__ */ _ipv6(ZodIPv6, params));
	},
	cidrv4(params) {
		return this.check(/* @__PURE__ */ _cidrv4(ZodCIDRv4, params));
	},
	cidrv6(params) {
		return this.check(/* @__PURE__ */ _cidrv6(ZodCIDRv6, params));
	},
	e164(params) {
		return this.check(/* @__PURE__ */ _e164(ZodE164, params));
	},
	datetime(params) {
		return this.check(/* @__PURE__ */ _isoDateTime(ZodISODateTime, params));
	},
	date(params) {
		return this.check(/* @__PURE__ */ _isoDate(ZodISODate, params));
	},
	time(params) {
		return this.check(/* @__PURE__ */ _isoTime(ZodISOTime, params));
	},
	duration(params) {
		return this.check(/* @__PURE__ */ _isoDuration(ZodISODuration, params));
	}
});
function string(params) {
	return /* @__PURE__ */ _string(ZodString, params);
}
const ZodStringFormat = /*@__PURE__*/ $constructor("ZodStringFormat", (inst, def) => {
	$ZodStringFormat.init(inst, def);
	_ZodString.init(inst, def);
});
const ZodISODateTime = /*@__PURE__*/ $constructor("ZodISODateTime", (inst, def) => {
	$ZodISODateTime.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodISODate = /*@__PURE__*/ $constructor("ZodISODate", (inst, def) => {
	$ZodISODate.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodISOTime = /*@__PURE__*/ $constructor("ZodISOTime", (inst, def) => {
	$ZodISOTime.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodISODuration = /*@__PURE__*/ $constructor("ZodISODuration", (inst, def) => {
	$ZodISODuration.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodEmail = /*@__PURE__*/ $constructor("ZodEmail", (inst, def) => {
	$ZodEmail.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodGUID = /*@__PURE__*/ $constructor("ZodGUID", (inst, def) => {
	$ZodGUID.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodUUID = /*@__PURE__*/ $constructor("ZodUUID", (inst, def) => {
	$ZodUUID.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodURL = /*@__PURE__*/ $constructor("ZodURL", (inst, def) => {
	$ZodURL.init(inst, def);
	ZodStringFormat.init(inst, def);
});
function url(params) {
	return /* @__PURE__ */ _url(ZodURL, params);
}
const ZodEmoji = /*@__PURE__*/ $constructor("ZodEmoji", (inst, def) => {
	$ZodEmoji.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodNanoID = /*@__PURE__*/ $constructor("ZodNanoID", (inst, def) => {
	$ZodNanoID.init(inst, def);
	ZodStringFormat.init(inst, def);
});
/**
* @deprecated CUID v1 is deprecated by its authors due to information leakage
* (timestamps embedded in the id). Use {@link ZodCUID2} instead.
* See https://github.com/paralleldrive/cuid.
*/
const ZodCUID = /*@__PURE__*/ $constructor("ZodCUID", (inst, def) => {
	$ZodCUID.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodCUID2 = /*@__PURE__*/ $constructor("ZodCUID2", (inst, def) => {
	$ZodCUID2.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodULID = /*@__PURE__*/ $constructor("ZodULID", (inst, def) => {
	$ZodULID.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodXID = /*@__PURE__*/ $constructor("ZodXID", (inst, def) => {
	$ZodXID.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodKSUID = /*@__PURE__*/ $constructor("ZodKSUID", (inst, def) => {
	$ZodKSUID.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodIPv4 = /*@__PURE__*/ $constructor("ZodIPv4", (inst, def) => {
	$ZodIPv4.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodIPv6 = /*@__PURE__*/ $constructor("ZodIPv6", (inst, def) => {
	$ZodIPv6.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodCIDRv4 = /*@__PURE__*/ $constructor("ZodCIDRv4", (inst, def) => {
	$ZodCIDRv4.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodCIDRv6 = /*@__PURE__*/ $constructor("ZodCIDRv6", (inst, def) => {
	$ZodCIDRv6.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodBase64 = /*@__PURE__*/ $constructor("ZodBase64", (inst, def) => {
	$ZodBase64.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodBase64URL = /*@__PURE__*/ $constructor("ZodBase64URL", (inst, def) => {
	$ZodBase64URL.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodE164 = /*@__PURE__*/ $constructor("ZodE164", (inst, def) => {
	$ZodE164.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodJWT = /*@__PURE__*/ $constructor("ZodJWT", (inst, def) => {
	$ZodJWT.init(inst, def);
	ZodStringFormat.init(inst, def);
});
const ZodNumber = /*@__PURE__*/ $constructor("ZodNumber", (inst, def) => {
	$ZodNumber.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => numberProcessor(inst, ctx, json, params);
	inst.isFinite = true;
}, /*@__PURE__*/ derived({
	minValue: (inst) => {
		const { minimum, exclusiveMinimum } = aggregateChecks(inst);
		return Math.max(minimum ?? Number.NEGATIVE_INFINITY, exclusiveMinimum ?? Number.NEGATIVE_INFINITY);
	},
	maxValue: (inst) => {
		const { maximum, exclusiveMaximum } = aggregateChecks(inst);
		return Math.min(maximum ?? Number.POSITIVE_INFINITY, exclusiveMaximum ?? Number.POSITIVE_INFINITY);
	},
	isInt: (inst) => {
		const { isInt, multipleOf } = aggregateChecks(inst);
		return !!isInt || !!multipleOf?.some(Number.isSafeInteger);
	},
	format: (inst) => aggregateChecks(inst).format ?? null
}, {
	gt(value, params) {
		return this.check(/* @__PURE__ */ _gt(value, params));
	},
	gte(value, params) {
		return this.check(/* @__PURE__ */ _gte(value, params));
	},
	min(value, params) {
		return this.check(/* @__PURE__ */ _gte(value, params));
	},
	lt(value, params) {
		return this.check(/* @__PURE__ */ _lt(value, params));
	},
	lte(value, params) {
		return this.check(/* @__PURE__ */ _lte(value, params));
	},
	max(value, params) {
		return this.check(/* @__PURE__ */ _lte(value, params));
	},
	int(params) {
		return this.check(int(params));
	},
	safe(params) {
		return this.check(int(params));
	},
	positive(params) {
		return this.check(/* @__PURE__ */ _gt(0, params));
	},
	nonnegative(params) {
		return this.check(/* @__PURE__ */ _gte(0, params));
	},
	negative(params) {
		return this.check(/* @__PURE__ */ _lt(0, params));
	},
	nonpositive(params) {
		return this.check(/* @__PURE__ */ _lte(0, params));
	},
	multipleOf(value, params) {
		return this.check(/* @__PURE__ */ _multipleOf(value, params));
	},
	step(value, params) {
		return this.check(/* @__PURE__ */ _multipleOf(value, params));
	},
	finite() {
		return this;
	}
}));
function number$1(params) {
	return /* @__PURE__ */ _number(ZodNumber, params);
}
const ZodNumberFormat = /*@__PURE__*/ $constructor("ZodNumberFormat", (inst, def) => {
	$ZodNumberFormat.init(inst, def);
	ZodNumber.init(inst, def);
});
function int(params) {
	return /* @__PURE__ */ _int(ZodNumberFormat, params);
}
const ZodBoolean = /*@__PURE__*/ $constructor("ZodBoolean", (inst, def) => {
	$ZodBoolean.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => booleanProcessor(inst, ctx, json, params);
});
function boolean(params) {
	return /* @__PURE__ */ _boolean(ZodBoolean, params);
}
const ZodAny = /*@__PURE__*/ $constructor("ZodAny", (inst, def) => {
	$ZodAny.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => void 0;
});
function any() {
	return /* @__PURE__ */ _any(ZodAny);
}
const ZodUnknown = /*@__PURE__*/ $constructor("ZodUnknown", (inst, def) => {
	$ZodUnknown.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => void 0;
});
function unknown() {
	return /* @__PURE__ */ _unknown(ZodUnknown);
}
const ZodNever = /*@__PURE__*/ $constructor("ZodNever", (inst, def) => {
	$ZodNever.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => neverProcessor(inst, ctx, json, params);
});
function never(params) {
	return /* @__PURE__ */ _never(ZodNever, params);
}
const ZodArray = /*@__PURE__*/ $constructor("ZodArray", (inst, def) => {
	_ensureDefaultMemoizer();
	$ZodArray.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => arrayProcessor(inst, ctx, json, params);
	inst.element = def.element;
}, {
	min(n, params) {
		return this.check(/* @__PURE__ */ _minLength(n, params));
	},
	nonempty(params) {
		return this.check(/* @__PURE__ */ _minLength(1, params));
	},
	max(n, params) {
		return this.check(/* @__PURE__ */ _maxLength(n, params));
	},
	length(n, params) {
		return this.check(/* @__PURE__ */ _length(n, params));
	},
	unwrap() {
		return this.element;
	}
});
function array$1(element, params) {
	return /* @__PURE__ */ _array(ZodArray, element, params);
}
const ZodObject = /*@__PURE__*/ $constructor("ZodObject", (inst, def) => {
	_ensureDefaultMemoizer();
	$ZodObjectJIT.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => objectProcessor(inst, ctx, json, params);
	installLazyProp(inst, "shape", (self) => self._zod.def.shape, false);
}, {
	keyof() {
		return _enum(Object.keys(this._zod.def.shape));
	},
	catchall(catchall) {
		return this.clone(mergeDefs(this._zod.def, { catchall }));
	},
	passthrough() {
		return this.clone(mergeDefs(this._zod.def, { catchall: unknown() }));
	},
	loose() {
		return this.clone(mergeDefs(this._zod.def, { catchall: unknown() }));
	},
	strict() {
		return this.clone(mergeDefs(this._zod.def, { catchall: never() }));
	},
	strip() {
		return this.clone(mergeDefs(this._zod.def, { catchall: void 0 }));
	},
	extend(incoming) {
		return extend(this, incoming);
	},
	safeExtend(incoming) {
		return safeExtend(this, incoming);
	},
	merge(other) {
		return merge(this, other);
	},
	pick(mask) {
		return pick(this, mask);
	},
	omit(mask) {
		return omit(this, mask);
	},
	partial(...args) {
		return partial(ZodOptional, this, args[0]);
	},
	exactPartial(...args) {
		return partial(ZodExactOptional, this, args[0], "exactPartial");
	},
	required(...args) {
		return required(ZodNonOptional, this, args[0]);
	}
});
function object(shape, params) {
	const def = {
		type: "object",
		shape: shape ?? {},
		...normalizeParams(params)
	};
	return new ZodObject(def);
}
const ZodUnion = /*@__PURE__*/ $constructor("ZodUnion", (inst, def) => {
	$ZodUnion.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => unionProcessor(inst, ctx, json, params);
	inst.options = def.options;
});
function union(options, params) {
	return new ZodUnion({
		type: "union",
		options,
		...normalizeParams(params)
	});
}
const ZodDiscriminatedUnion = /*@__PURE__*/ $constructor("ZodDiscriminatedUnion", (inst, def) => {
	ZodUnion.init(inst, def);
	$ZodDiscriminatedUnion.init(inst, def);
});
function discriminatedUnion(discriminator, options, params) {
	return new ZodDiscriminatedUnion({
		type: "union",
		options,
		discriminator,
		...normalizeParams(params)
	});
}
const ZodIntersection = /*@__PURE__*/ $constructor("ZodIntersection", (inst, def) => {
	$ZodIntersection.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => intersectionProcessor(inst, ctx, json, params);
});
function intersection(left, right) {
	return new ZodIntersection({
		type: "intersection",
		left,
		right
	});
}
const ZodRecord = /*@__PURE__*/ $constructor("ZodRecord", (inst, def) => {
	_ensureDefaultMemoizer();
	$ZodRecord.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => recordProcessor(inst, ctx, json, params);
	inst.keyType = def.keyType;
	inst.valueType = def.valueType;
});
function record(keyType, valueType, params) {
	if (!valueType || !valueType._zod) return new ZodRecord({
		type: "record",
		keyType: string(),
		valueType: keyType,
		...normalizeParams(valueType)
	});
	return new ZodRecord({
		type: "record",
		keyType,
		valueType,
		...normalizeParams(params)
	});
}
function partialRecord(keyType, valueType, params) {
	return new ZodRecord({
		type: "record",
		keyType,
		valueType,
		...normalizeParams(params),
		partial: true
	});
}
const ZodEnum = /*@__PURE__*/ $constructor("ZodEnum", (inst, def) => {
	$ZodEnum.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => enumProcessor(inst, ctx, json, params);
	inst.enum = def.entries;
	inst.options = [...inst._zod.values];
	const keys = new Set(Object.keys(def.entries));
	inst.extract = (values, params) => {
		const newEntries = {};
		for (const value of values) if (keys.has(value)) newEntries[value] = def.entries[value];
		else throw new Error(`Key ${value} not found in enum`);
		return new ZodEnum({
			...def,
			checks: [],
			...normalizeParams(params),
			entries: newEntries
		});
	};
	inst.exclude = (values, params) => {
		const newEntries = { ...def.entries };
		for (const value of values) if (keys.has(value)) delete newEntries[value];
		else throw new Error(`Key ${value} not found in enum`);
		return new ZodEnum({
			...def,
			checks: [],
			...normalizeParams(params),
			entries: newEntries
		});
	};
});
function _enum(values, params) {
	const entries = Array.isArray(values) ? Object.fromEntries(values.map((v) => [v, v])) : values;
	return new ZodEnum({
		type: "enum",
		entries,
		...normalizeParams(params)
	});
}
const ZodLiteral = /*@__PURE__*/ $constructor("ZodLiteral", (inst, def) => {
	$ZodLiteral.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => literalProcessor(inst, ctx, json, params);
	inst.values = new Set(def.values);
	Object.defineProperty(inst, "value", { get() {
		if (def.values.length > 1) throw new Error("This schema contains multiple valid literal values. Use `.values` instead.");
		return def.values[0];
	} });
});
function literal$1(value, params) {
	return new ZodLiteral({
		type: "literal",
		values: Array.isArray(value) ? value : [value],
		...normalizeParams(params)
	});
}
const ZodTransform = /*@__PURE__*/ $constructor("ZodTransform", (inst, def) => {
	_ensureDefaultMemoizer();
	$ZodTransform.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => transformProcessor(inst, ctx, json, params);
	inst._zod.parse = (payload, _ctx) => {
		if (_ctx.direction === "backward") throw new $ZodEncodeError(inst.constructor.name);
		payload.addIssue = (issue$1) => {
			if (typeof issue$1 === "string") payload.issues.push(issue(issue$1, payload.value, def));
			else {
				const _issue = issue$1;
				if (_issue.fatal) _issue.continue = false;
				_issue.code ?? (_issue.code = "custom");
				if (!("input" in _issue)) _issue.input = payload.value;
				_issue.inst ?? (_issue.inst = inst);
				payload.issues.push(issue(_issue));
			}
		};
		const output = def.transform(payload.value, payload);
		if (output instanceof Promise) return output.then((output) => {
			payload.value = output;
			return payload;
		});
		payload.value = output;
		return payload;
	};
});
function transform(fn) {
	return new ZodTransform({
		type: "transform",
		transform: fn
	});
}
const ZodOptional = /*@__PURE__*/ $constructor("ZodOptional", (inst, def) => {
	$ZodOptional.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => optionalProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
});
function optional(innerType) {
	return new ZodOptional({
		type: "optional",
		innerType
	});
}
const ZodExactOptional = /*@__PURE__*/ $constructor("ZodExactOptional", (inst, def) => {
	$ZodExactOptional.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => optionalProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
});
function exactOptional(innerType) {
	return new ZodExactOptional({
		type: "optional",
		innerType
	});
}
const ZodNullable = /*@__PURE__*/ $constructor("ZodNullable", (inst, def) => {
	$ZodNullable.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => nullableProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
});
function nullable(innerType) {
	return new ZodNullable({
		type: "nullable",
		innerType
	});
}
const ZodDefault = /*@__PURE__*/ $constructor("ZodDefault", (inst, def) => {
	$ZodDefault.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => defaultProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
	inst.removeDefault = inst.unwrap;
});
function _default(innerType, defaultValue) {
	return new ZodDefault({
		type: "default",
		innerType,
		get defaultValue() {
			return typeof defaultValue === "function" ? defaultValue() : shallowClone(defaultValue);
		}
	});
}
const ZodPrefault = /*@__PURE__*/ $constructor("ZodPrefault", (inst, def) => {
	$ZodPrefault.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => prefaultProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
});
function prefault(innerType, defaultValue) {
	return new ZodPrefault({
		type: "prefault",
		innerType,
		get defaultValue() {
			return typeof defaultValue === "function" ? defaultValue() : shallowClone(defaultValue);
		}
	});
}
const ZodNonOptional = /*@__PURE__*/ $constructor("ZodNonOptional", (inst, def) => {
	$ZodNonOptional.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => nonoptionalProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
});
function nonoptional(innerType, params) {
	return new ZodNonOptional({
		type: "nonoptional",
		innerType,
		...normalizeParams(params)
	});
}
const ZodCatch = /*@__PURE__*/ $constructor("ZodCatch", (inst, def) => {
	$ZodCatch.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => catchProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
	inst.removeCatch = inst.unwrap;
});
function _catch(innerType, catchValue) {
	return new ZodCatch({
		type: "catch",
		innerType,
		catchValue: typeof catchValue === "function" ? catchValue : constantCatch(catchValue)
	});
}
const ZodPipe = /*@__PURE__*/ $constructor("ZodPipe", (inst, def) => {
	$ZodPipe.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => pipeProcessor(inst, ctx, json, params);
	inst.in = def.in;
	inst.out = def.out;
});
function pipe(in_, out) {
	return new ZodPipe({
		type: "pipe",
		in: in_,
		out
	});
}
const ZodReadonly = /*@__PURE__*/ $constructor("ZodReadonly", (inst, def) => {
	$ZodReadonly.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => readonlyProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.innerType;
});
function readonly(innerType) {
	return new ZodReadonly({
		type: "readonly",
		innerType
	});
}
const ZodLazy = /*@__PURE__*/ $constructor("ZodLazy", (inst, def) => {
	$ZodLazy.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => lazyProcessor(inst, ctx, json, params);
	inst.unwrap = () => inst._zod.def.getter();
});
function lazy(getter) {
	return new ZodLazy({
		type: "lazy",
		getter
	});
}
const ZodCustom = /*@__PURE__*/ $constructor("ZodCustom", (inst, def) => {
	$ZodCustom.init(inst, def);
	ZodType.init(inst, def);
	inst._zod.processJSONSchema = (ctx, json, params) => customProcessor(inst, ctx, json, params);
});
function refine(fn, _params = {}) {
	return /* @__PURE__ */ _refine(ZodCustom, fn, _params);
}
function superRefine(fn, params) {
	return /* @__PURE__ */ _superRefine(fn, params);
}
//#endregion
//#region ../../node_modules/.pnpm/@openuidev+lang-core@1.0.1_zod@4.6.7/node_modules/@openuidev/lang-core/dist/index.mjs
/** WeakSet tracks reactive schemas without mutating the schema objects. */
const reactiveSchemas = /* @__PURE__ */ new WeakSet();
/** Mark a schema as reactive. Called by framework adapters' reactive() function. */
function markReactive(schema) {
	reactiveSchemas.add(schema);
}
/** Check if a schema was marked reactive. Used by Zod introspection for $binding<> prefix. */
function isReactiveSchema(schema) {
	return typeof schema === "object" && schema !== null && reactiveSchemas.has(schema);
}
const schemaIdTags = /* @__PURE__ */ new WeakMap();
/**
* Tag a schema with an ID for prompt signatures.
* Use for non-component schemas that need friendly type names (e.g. ActionExpression).
* This affects prompt output only, not JSON Schema $defs.
*/
function tagSchemaId(schema, id) {
	schemaIdTags.set(schema, id);
}
const actionRefTags = /* @__PURE__ */ new WeakMap();
function actionRef(name, data) {
	actionRefTags.set(data, name);
	return data;
}
function copySchemaTags(from, to) {
	const id = schemaIdTags.get(from);
	if (id) schemaIdTags.set(to, id);
	const action = actionRefTags.get(from);
	if (action) actionRefTags.set(to, action);
}
function assertV4Schema(schema, componentName) {
	if (schema != null && typeof schema === "object" && "_def" in schema && !("_zod" in schema)) throw new Error(`[OpenUI] Component "${componentName}" was defined with a Zod 3 schema. OpenUI requires Zod 4 schemas. If you're on zod@3.25+, import from "zod/v4" instead of "zod". See: https://zod.dev/v4/versioning`);
}
function getZodDef(schema) {
	return schema?._zod?.def;
}
function getZodType(schema) {
	return getZodDef(schema)?.type;
}
function isOptionalType(schema) {
	const type = getZodType(schema);
	return type === "optional" || type === "default" || type === "nullable";
}
function unwrap(schema) {
	let s = schema;
	let def = getZodDef(s);
	while (def?.type === "optional" || def?.type === "default" || def?.type === "nullable") {
		s = def.innerType;
		def = getZodDef(s);
	}
	return s;
}
function isArrayType(schema) {
	return getZodType(unwrap(schema)) === "array";
}
function getArrayInnerType(schema) {
	const def = getZodDef(unwrap(schema));
	if (def?.type === "array") return def.element ?? def.innerType;
}
function getEnumValues(schema) {
	const def = getZodDef(unwrap(schema));
	if (def?.type !== "enum") return void 0;
	if (Array.isArray(def.values)) return def.values;
	if (def.entries && typeof def.entries === "object") return Object.keys(def.entries);
}
function getSchemaId(schema, reg) {
	try {
		const meta = reg?.get(schema);
		if (meta?.id) return meta.id;
	} catch {}
	if (typeof schema === "object" && schema !== null) return schemaIdTags.get(schema);
}
function getUnionOptions(schema) {
	const def = getZodDef(schema);
	if (def?.type === "union" && Array.isArray(def.options)) return def.options;
}
function getObjectShape(schema) {
	const def = getZodDef(schema);
	if (def?.type === "object" && def.shape && typeof def.shape === "object") return def.shape;
}
/**
* Resolve the type annotation for a schema field.
* Returns a human-readable type string for the schema.
* If the schema is marked reactive(), prefixes with "$binding<...>".
*/
function resolveTypeAnnotation(schema, reg) {
	const isReactive = isReactiveSchema(schema);
	const baseType = resolveBaseType(unwrap(schema), reg);
	if (!baseType) return void 0;
	return isReactive ? `$binding<${baseType}>` : baseType;
}
function resolveBaseType(inner, reg) {
	const actionRef = typeof inner === "object" && inner !== null && actionRefTags.get(inner);
	if (actionRef) return `@${actionRef}`;
	const directId = getSchemaId(inner, reg);
	if (directId) return directId;
	const unionOpts = getUnionOptions(inner);
	if (unionOpts) {
		const names = unionOpts.map((o) => resolveTypeAnnotation(o, reg)).filter(Boolean);
		if (names.length > 0) return names.join(" | ");
	}
	if (isArrayType(inner)) {
		const arrayInner = getArrayInnerType(inner);
		if (!arrayInner) return void 0;
		const innerType = resolveTypeAnnotation(arrayInner, reg);
		if (innerType) return getUnionOptions(unwrap(arrayInner)) !== void 0 ? `(${innerType})[]` : `${innerType}[]`;
		return;
	}
	const zodType = getZodType(inner);
	if (zodType === "string") return "string";
	if (zodType === "number") return "number";
	if (zodType === "boolean") return "boolean";
	if (zodType === "any") return "any";
	if (zodType === "record") {
		const def = getZodDef(inner);
		return `Record<${resolveTypeAnnotation(def?.keyType, reg) ?? "string"}, ${resolveTypeAnnotation(def?.valueType, reg) ?? "any"}>`;
	}
	const enumVals = getEnumValues(inner);
	if (enumVals) return enumVals.map((v) => `"${v}"`).join(" | ");
	if (zodType === "literal") {
		const vals = getZodDef(inner)?.values;
		if (Array.isArray(vals) && vals.length === 1) {
			const v = vals[0];
			return typeof v === "string" ? `"${v}"` : String(v);
		}
	}
	const shape = getObjectShape(inner);
	if (shape) return `{${Object.entries(shape).map(([name, fieldSchema]) => {
		const opt = isOptionalType(fieldSchema) ? "?" : "";
		const fieldType = resolveTypeAnnotation(fieldSchema, reg);
		return fieldType ? `${name}${opt}: ${fieldType}` : `${name}${opt}`;
	}).join(", ")}}`;
	return "any";
}
function analyzeFields(shape, reg) {
	return Object.entries(shape).map(([name, schema]) => ({
		name,
		isOptional: isOptionalType(schema),
		isArray: isArrayType(schema),
		typeAnnotation: resolveTypeAnnotation(schema, reg)
	}));
}
function buildSignature(componentName, fields) {
	return `${componentName}(${fields.map((f) => {
		if (f.typeAnnotation) return f.isOptional ? `${f.name}?: ${f.typeAnnotation}` : `${f.name}: ${f.typeAnnotation}`;
		if (f.isArray) return f.isOptional ? `[${f.name}]?` : `[${f.name}]`;
		return f.isOptional ? `${f.name}?` : f.name;
	}).join(", ")})`;
}
/**
* Prompt signature of a component, function or action: `Name(a: T, b?: U)`,
* plus ` → R` when it declares a return type. Key order is the positional order.
*/
function schemaSignature(name, params, returns, reg) {
	const signature = buildSignature(name, analyzeFields(params._zod.def.shape, reg));
	const type = returns && resolveTypeAnnotation(returns, reg);
	return type ? `${signature} → ${type}` : signature;
}
const fail = (message) => {
	throw new Error(`[extend] ${message}`);
};
function extendDefinition(base, ext) {
	const changes = applyComponentVerbs(base, ext.components);
	const placements = placeInSlots(changes, findContentSlots(changes));
	return {
		...base,
		id: void 0,
		components: rebuildComponents(changes, placements),
		componentGroups: withoutRemoved(base.componentGroups, changes.removed),
		functions: [...base.functions ?? [], ...ext.functions?.add ?? []],
		actions: [...base.actions ?? [], ...ext.actions?.add ?? []]
	};
}
function applyComponentVerbs(base, verbs = {}) {
	const byName = new Map(base.components.map((c) => [c.name, c]));
	const nameOf = new Map(base.components.map((c) => [c.props, c.name]));
	const slotRequests = /* @__PURE__ */ new Map();
	const touched = /* @__PURE__ */ new Set();
	const put = (comp) => {
		byName.set(comp.name, comp);
		nameOf.set(comp.props, comp.name);
		touched.add(comp.name);
	};
	for (const entry of verbs.add ?? []) {
		const { component, slots } = "slots" in entry ? entry : {
			component: entry,
			slots: void 0
		};
		const name = component.name;
		if (byName.has(name)) fail(`Component "${name}" already exists. Use override.`);
		if (slots?.length === 0) fail(`"slots" for "${name}" is empty. Omit it to only list it.`);
		put(component);
		if (slots) slotRequests.set(name, slots);
	}
	const overridden = /* @__PURE__ */ new Set();
	for (const comp of verbs.override ?? []) {
		if (!byName.has(comp.name)) fail(`Cannot override "${comp.name}": not in the library. Use add.`);
		if (overridden.has(comp.name)) fail(`Component "${comp.name}" is overridden twice.`);
		overridden.add(comp.name);
		put(comp);
	}
	const removed = new Set(verbs.remove);
	for (const name of removed) {
		if (touched.has(name)) fail(`Cannot remove "${name}": it is added or overridden in the same call.`);
		if (!byName.delete(name)) fail(`Cannot remove "${name}": not in the library.`);
		if (name === base.root) fail(`Cannot remove "${name}": it is the library root.`);
	}
	return {
		byName,
		nameOf,
		slotRequests,
		removed
	};
}
function slotUnion(schema, nameOf) {
	const inner = unwrap(schema);
	const def = getZodDef(inner);
	if (def?.type === "array") return slotUnion(def.element, nameOf);
	return getUnionOptions(inner)?.some((o) => nameOf.has(o)) ? inner : void 0;
}
function findContentSlots({ byName, nameOf }) {
	const slots = [];
	for (const comp of byName.values()) for (const [prop, schema] of Object.entries(comp.props.shape)) if (slotUnion(schema, nameOf)) slots.push(`${comp.name}.${prop}`);
	return slots;
}
function placeInSlots(changes, slots) {
	const placements = /* @__PURE__ */ new Map();
	for (const [name, requested] of changes.slotRequests) for (const slot of requested) {
		const path = resolveSlot(slot, name, slots, changes.byName);
		const placed = placements.get(path) ?? [];
		if (!placed.includes(name)) placements.set(path, [...placed, name]);
	}
	return placements;
}
function resolveSlot(slot, name, slots, byName) {
	if (slots.includes(slot)) return slot;
	const parent = slot.split(".")[0];
	const candidates = slots.filter((s) => s.startsWith(`${parent}.`));
	if (!slot.includes(".") && candidates.length === 1) return candidates[0];
	const what = `Slot "${slot}" for "${name}"`;
	if (!byName.has(parent)) fail(`${what}: "${parent}" is not in the library.`);
	if (!candidates.length) fail(`${what}: "${parent}" has no content slot (a prop that is a union of components, or an optional or array of one).`);
	return fail(`${what} must be one content slot. Candidates: ${candidates.join(", ")}.`);
}
function rebuildComponents(changes, placements) {
	const { byName, nameOf, removed } = changes;
	const final = new Map(byName);
	const shapes = /* @__PURE__ */ new Map();
	for (const name of findRebuilt(changes, placements)) {
		const comp = byName.get(name);
		const shape = {};
		const props = cloneSchema(comp.props, { get shape() {
			return shape;
		} });
		final.set(name, {
			...comp,
			props,
			ref: props
		});
		shapes.set(name, shape);
	}
	const finalProps = (name) => final.get(name).props;
	const onlyType = (name, slot) => fail(`Cannot remove "${name}": it is the only type allowed in ${slot.path}.`);
	const rebind = (schema, slot, memo) => {
		const name = nameOf.get(schema);
		if (name !== void 0) {
			if (removed.has(name)) onlyType(name, slot);
			return finalProps(name);
		}
		const def = getZodDef(schema);
		if (!def || def.type === "lazy") return schema;
		if (memo.has(schema)) return memo.get(schema);
		memo.set(schema, schema);
		const walk = (child) => rebind(child, slot, memo);
		const patch = {};
		const options = getUnionOptions(schema);
		const holdsComponents = options?.some((o) => nameOf.has(o));
		for (const [key, value] of Object.entries(def)) {
			if (key === "checks" || holdsComponents && key === "options") continue;
			const next = rebindField(key, value, walk);
			if (!sameField(next, value)) patch[key] = next;
		}
		if (holdsComponents) {
			const kept = options.filter((o) => !removed.has(nameOf.get(o) ?? "")).map(walk);
			const added = schema === slot.union ? slot.added.filter((a) => !kept.includes(a)) : [];
			if (!kept.length && !added.length) onlyType(nameOf.get(options[0]), slot);
			const next = [...kept, ...added];
			if (!sameField(next, options)) patch.options = next;
		}
		const out = Object.keys(patch).length ? cloneSchema(schema, patch) : schema;
		memo.set(schema, out);
		return out;
	};
	for (const [name, shape] of shapes) for (const [prop, schema] of Object.entries(byName.get(name).props.shape)) {
		const path = `${name}.${prop}`;
		const added = (placements.get(path) ?? []).map(finalProps);
		shape[prop] = rebind(schema, {
			path,
			union: slotUnion(schema, nameOf),
			added
		}, /* @__PURE__ */ new Map());
	}
	return [...final.values()];
}
function findRebuilt({ byName, nameOf, removed }, placements) {
	const nested = /* @__PURE__ */ new Map();
	for (const [name, comp] of byName) {
		const found = /* @__PURE__ */ new Set();
		for (const schema of Object.values(comp.props.shape)) nestedComponents(schema, nameOf, found);
		nested.set(name, found);
	}
	const stale = (s) => {
		const name = nameOf.get(s);
		return removed.has(name) || byName.get(name).props !== s;
	};
	const slotted = new Set([...placements.keys()].map((path) => path.split(".")[0]));
	const rebuilt = new Set([...byName.keys()].filter((n) => slotted.has(n)));
	for (const [name, found] of nested) if ([...found].some(stale)) rebuilt.add(name);
	for (let grew = true; grew;) {
		grew = false;
		for (const [name, found] of nested) {
			if (rebuilt.has(name) || ![...found].some((s) => rebuilt.has(nameOf.get(s)))) continue;
			rebuilt.add(name);
			grew = true;
		}
	}
	return rebuilt;
}
function nestedComponents(schema, nameOf, found, seen = /* @__PURE__ */ new Set()) {
	if (nameOf.has(schema)) return void found.add(schema);
	const def = getZodDef(schema);
	if (!def || def.type === "lazy" || seen.has(schema)) return;
	seen.add(schema);
	for (const [key, value] of Object.entries(def)) {
		if (key === "checks") continue;
		rebindField(key, value, (child) => nestedComponents(child, nameOf, found, seen));
	}
}
function rebindField(key, value, walk) {
	if (getZodDef(value)) return walk(value);
	if (Array.isArray(value)) return value.map(walk);
	if (key !== "shape") return value;
	const shape = {};
	for (const [prop, child] of Object.entries(value)) shape[prop] = walk(child);
	return shape;
}
function sameField(next, old) {
	if (next === old) return true;
	if (getZodDef(next)) return false;
	const entries = Object.entries(next);
	return entries.length === Object.keys(old).length && entries.every(([i, c]) => c === old[i]);
}
function cloneSchema(s, patch) {
	const schema = s;
	const copy = clone(schema, mergeDefs(schema._zod.def, patch));
	copySchemaTags(schema, copy);
	if (isReactiveSchema(schema)) markReactive(copy);
	const meta = globalRegistry.get(schema);
	if (meta) globalRegistry.add(copy, meta);
	return copy;
}
function withoutRemoved(groups, removed) {
	return groups?.map((g) => ({
		...g,
		components: g.components.filter((n) => !removed.has(n))
	})).filter((g) => g.components.length);
}
function assertParamsObject(params, name) {
	assertV4Schema(params, name);
	if (params?._zod?.def.type !== "object") throw new Error(`[OpenUI] "${name}" params must be a z.object().`);
}
/** createLibrary({ functions: [defineFunction({name: "Percent", ...})] }) */
function defineFunction(config) {
	assertParamsObject(config.params, config.name);
	if (config.returns) assertV4Schema(config.returns, config.name);
	return config;
}
/** Define a library action for `createLibrary({ actions })`. */
function defineAction(config) {
	assertParamsObject(config.params, config.name);
	const data = object({
		type: literal$1(config.name),
		params: config.params
	});
	return {
		...config,
		ref: actionRef(config.name, data)
	};
}
/** Built-in functions and action steps (defined like library ones), and reserved calls. */
/** Resolve a field path on an object. Supports dot-paths: "state.name" → obj.state.name */
function resolveField(obj, path) {
	if (!path || obj == null) return void 0;
	if (!path.includes(".")) return obj[path];
	let cur = obj;
	for (const p of path.split(".")) {
		if (cur == null) return void 0;
		cur = cur[p];
	}
	return cur;
}
function toNumber(val) {
	if (typeof val === "number") return val;
	if (typeof val === "string") {
		const n = Number(val);
		return isNaN(n) ? 0 : n;
	}
	if (typeof val === "boolean") return val ? 1 : 0;
	return 0;
}
const sumOf = (arr) => arr.reduce((a, b) => a + toNumber(b), 0);
const array = () => array$1(any());
const numbers = () => object({ numbers: array$1(number$1()) });
const number = () => object({ number: number$1() });
const builtins = [
	defineFunction({
		name: "Count",
		description: "Returns array length",
		params: object({ array: array() }),
		returns: number$1(),
		fn: ({ array }) => Array.isArray(array) ? array.length : 0
	}),
	defineFunction({
		name: "First",
		description: "Returns first element of array",
		params: object({ array: array() }),
		returns: any(),
		fn: ({ array }) => Array.isArray(array) ? array[0] ?? null : null
	}),
	defineFunction({
		name: "Last",
		description: "Returns last element of array",
		params: object({ array: array() }),
		returns: any(),
		fn: ({ array }) => Array.isArray(array) ? array[array.length - 1] ?? null : null
	}),
	defineFunction({
		name: "Sum",
		description: "Sum of numeric array",
		params: numbers(),
		returns: number$1(),
		fn: ({ numbers }) => Array.isArray(numbers) ? sumOf(numbers) : 0
	}),
	defineFunction({
		name: "Avg",
		description: "Average of numeric array",
		params: numbers(),
		returns: number$1(),
		fn: ({ numbers }) => Array.isArray(numbers) && numbers.length ? sumOf(numbers) / numbers.length : 0
	}),
	defineFunction({
		name: "Min",
		description: "Minimum value in array",
		params: numbers(),
		returns: number$1(),
		fn: ({ numbers }) => Array.isArray(numbers) && numbers.length ? numbers.reduce((acc, b) => Math.min(acc, toNumber(b)), toNumber(numbers[0])) : 0
	}),
	defineFunction({
		name: "Max",
		description: "Maximum value in array",
		params: numbers(),
		returns: number$1(),
		fn: ({ numbers }) => Array.isArray(numbers) && numbers.length ? numbers.reduce((acc, b) => Math.max(acc, toNumber(b)), toNumber(numbers[0])) : 0
	}),
	defineFunction({
		name: "Sort",
		description: "Sort array by field. Direction: \"asc\" (default) or \"desc\"",
		params: object({
			array: array(),
			field: string(),
			direction: _enum(["asc", "desc"]).optional()
		}),
		returns: array(),
		fn: ({ array, field, direction }) => {
			if (!Array.isArray(array)) return array;
			const f = String(field ?? "");
			const desc = String(direction ?? "asc") === "desc";
			return [...array].sort((a, b) => {
				const av = f ? resolveField(a, f) : a;
				const bv = f ? resolveField(b, f) : b;
				const aIsNumeric = typeof av === "number" || typeof av === "string" && !isNaN(Number(av)) && av !== "";
				const bIsNumeric = typeof bv === "number" || typeof bv === "string" && !isNaN(Number(bv)) && bv !== "";
				if (aIsNumeric && bIsNumeric) {
					const diff = toNumber(av) - toNumber(bv);
					return desc ? -diff : diff;
				}
				const cmp = String(av ?? "").localeCompare(String(bv ?? ""));
				return desc ? -cmp : cmp;
			});
		}
	}),
	defineFunction({
		name: "Filter",
		description: "Filter array by field value",
		params: object({
			array: array(),
			field: string(),
			operator: _enum([
				"==",
				"!=",
				">",
				"<",
				">=",
				"<=",
				"contains"
			]),
			value: any()
		}),
		returns: array(),
		fn: ({ array, field, operator, value }) => {
			if (!Array.isArray(array)) return [];
			const f = String(field ?? "");
			const o = String(operator ?? "==");
			return array.filter((item) => {
				const v = f ? resolveField(item, f) : item;
				switch (o) {
					case "==": return v == value;
					case "!=": return v != value;
					case ">": return toNumber(v) > toNumber(value);
					case "<": return toNumber(v) < toNumber(value);
					case ">=": return toNumber(v) >= toNumber(value);
					case "<=": return toNumber(v) <= toNumber(value);
					case "contains": return String(v ?? "").includes(String(value ?? ""));
					default: return false;
				}
			});
		}
	}),
	defineFunction({
		name: "Round",
		description: "Round to N decimal places (default 0)",
		params: object({
			number: number$1(),
			decimals: number$1().optional()
		}),
		returns: number$1(),
		fn: ({ number, decimals }) => {
			const num = toNumber(number);
			const d = decimals != null ? toNumber(decimals) : 0;
			const factor = Math.pow(10, d);
			return Math.round(num * factor) / factor;
		}
	}),
	defineFunction({
		name: "Abs",
		description: "Absolute value",
		params: number(),
		returns: number$1(),
		fn: ({ number }) => Math.abs(toNumber(number))
	}),
	defineFunction({
		name: "Floor",
		description: "Round down to nearest integer",
		params: number(),
		returns: number$1(),
		fn: ({ number }) => Math.floor(toNumber(number))
	}),
	defineFunction({
		name: "Ceil",
		description: "Round up to nearest integer",
		params: number(),
		returns: number$1(),
		fn: ({ number }) => Math.ceil(toNumber(number))
	}),
	{
		name: "Each",
		description: "Evaluate template for each element. varName is the loop variable — use it ONLY inside the template expression (inline). Do NOT create a separate statement for the template.",
		params: object({
			array: array(),
			varName: string(),
			template: any()
		}),
		lazy: true
	}
];
/** All built-in functions by name, in prompt order. */
const BUILTINS = Object.fromEntries(builtins.map((b) => [b.name, b]));
/** Maps parser-level action step names → runtime step type values. Single source of truth. */
const ACTION_STEPS = {
	Run: "run",
	ToAssistant: "continue_conversation",
	OpenUrl: "open_url",
	Set: "set",
	Reset: "reset"
};
/** A schema that only names its type in prompt signatures, e.g. `$variable`. */
function named(id) {
	const schema = any();
	tagSchemaId(schema, id);
	return schema;
}
const openUrlData = () => object({
	type: literal$1("open_url"),
	url: string()
});
const toAssistantData = () => object({
	type: literal$1("continue_conversation"),
	context: string().optional()
});
const actionSchema = union([
	openUrlData(),
	toAssistantData(),
	object({
		type: string(),
		params: record(string(), any()).optional()
	})
]);
tagSchemaId(actionSchema, "ActionExpression");
/**
* Schema for a component's action prop: `action: action().optional()`. Tagged
* `ActionExpression`, so the prompt teaches the @step syntax (one @step, or
* Action([...]) for several). Its JSON schema describes the legacy `{ type, ... }`
* action objects, which also still work. Returns the same schema on every call.
*/
function action$1() {
	return actionSchema;
}
/** Refs of the built-in steps that have a legacy JSON shape, for restricted action slots. */
const steps = {
	OpenUrl: { ref: actionRef("OpenUrl", openUrlData()) },
	ToAssistant: { ref: actionRef("ToAssistant", toAssistantData()) }
};
/** The action `$defs` of every library, e.g. action: {$ref: "#/$defs/ActionExpression"}. */
const ACTION_DEFS = {
	ActionExpression: actionSchema,
	OpenUrl: steps.OpenUrl.ref,
	ToAssistant: steps.ToAssistant.ref
};
const builtinSteps$1 = [
	{
		...defineAction({
			name: "Run",
			description: "Execute a Mutation or re-fetch a Query (ref must be a declared Query/Mutation)",
			params: object({ ref: named("Query | Mutation") })
		}),
		lazy: true
	},
	{
		...defineAction({
			name: "ToAssistant",
			description: "Send a message to the assistant (for conversational buttons like \"Tell me more\", \"Explain this\"). The optional context is any value (object, array, string, number) passed to the assistant as hidden data, e.g. @ToAssistant(\"Show details\", {orderId: 42})",
			params: object({
				message: string(),
				context: any().optional()
			})
		}),
		ref: steps.ToAssistant.ref,
		step: ({ message, context }) => ({
			type: ACTION_STEPS.ToAssistant,
			message: String(message ?? ""),
			context: context ?? void 0
		})
	},
	{
		...defineAction({
			name: "OpenUrl",
			description: "Navigate to a URL",
			params: object({ url: string() })
		}),
		ref: steps.OpenUrl.ref,
		step: ({ url }) => ({
			type: ACTION_STEPS.OpenUrl,
			url: String(url ?? "")
		})
	},
	{
		...defineAction({
			name: "Set",
			description: "Set a $variable to a specific value",
			params: object({
				variable: named("$variable"),
				value: any()
			})
		}),
		lazy: true
	},
	{
		...defineAction({
			name: "Reset",
			description: "Reset $variables to their declared defaults; pass several to reset each (e.g. @Reset($title, $priority) restores $title=\"\" and $priority=\"medium\")",
			params: object({ variable: named("$variable") })
		}),
		lazy: true
	}
];
/** All built-in steps by name, in prompt order. */
const BUILTIN_STEPS = Object.fromEntries(builtinSteps$1.map((s) => [s.name, s]));
const callDef = (kind, def) => ({
	kind,
	params: Object.keys(def.params.shape).map((name) => ({
		name,
		required: false
	})),
	builtin: true,
	...def.lazy ? { lazy: true } : {}
});
/** The built-in functions, steps and Action: the base of every library's call registry. */
const BUILTIN_CALLS = new Map([
	...builtins.map((b) => [b.name, callDef("function", b)]),
	...builtinSteps$1.map((s) => [s.name, callDef("action", s)]),
	["Action", {
		kind: "action",
		params: [{
			name: "steps",
			required: true
		}],
		builtin: true,
		lazy: true
	}]
]);
function getCallDefs(cat) {
	return cat?.callDefs ?? BUILTIN_CALLS;
}
/** True for a built-in function, step, or Action (not a component). */
function isBuiltin(name) {
	return BUILTIN_CALLS.has(name);
}
/** Reserved statement-level call names — not builtins, not components */
const RESERVED_CALLS = {
	Query: "Query",
	Mutation: "Mutation"
};
/** Check if a name is a reserved statement call (Query, Mutation) */
function isReservedCall(name) {
	return name in RESERVED_CALLS;
}
const PARSER_PARSE_EVENT_NAME = "lang_core_parser_parse_used";
const PARSER_PARSE_SAMPLE_RATE = .1;
const SDK_VERSION = "1.0.1";
const STATE_KEY = Symbol.for("@openuidev/lang-core/telemetry/v1");
async function sha256(value) {
	const subtle = globalThis.crypto?.subtle;
	if (!subtle) throw new Error("Web Crypto is unavailable");
	const bytes = new TextEncoder().encode(value);
	const digest = await subtle.digest("SHA-256", bytes);
	return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}
function getProcess() {
	const candidate = globalThis.process;
	if (!candidate || typeof candidate !== "object") return void 0;
	return candidate;
}
function hasBrowserWindow() {
	const target = globalThis;
	return target.navigator?.product === "ReactNative" || Boolean(target.window && target.document);
}
function isBrowserWorker() {
	const workerGlobalScope = globalThis.WorkerGlobalScope;
	return Boolean(workerGlobalScope && workerGlobalScope.prototype.isPrototypeOf(globalThis));
}
function detectRuntime() {
	if (hasBrowserWindow()) return void 0;
	const target = globalThis;
	const processLike = getProcess();
	if (target.Bun && typeof target.Bun === "object") return {
		name: "bun",
		version: target.Bun.version,
		env: processLike?.env,
		process: processLike
	};
	if (target.Deno && typeof target.Deno === "object") return {
		name: "deno",
		version: target.Deno.version?.deno
	};
	if (typeof target.EdgeRuntime === "string") return {
		name: "edge",
		version: target.EdgeRuntime
	};
	if (typeof target.WebSocketPair === "function") return { name: "edge" };
	if (isBrowserWorker()) return void 0;
	if (processLike?.release?.name === "node" || typeof processLike?.versions?.node === "string" && processLike.versions.node.length > 0) return {
		name: "node",
		version: processLike.versions?.node,
		env: processLike.env,
		process: processLike
	};
}
function getEnvironment(env) {
	const value = env?.NODE_ENV;
	if (value === "production" || value === "development" || value === "test") return value;
	return "unknown";
}
function getState() {
	const registry = globalThis;
	registry[STATE_KEY] ??= { runtimeId: globalThis.crypto.randomUUID() };
	return registry[STATE_KEY];
}
function readGitOrigin(processLike) {
	const execFile = (processLike.getBuiltinModule?.("node:child_process"))?.execFile;
	if (!execFile) return Promise.resolve(void 0);
	return new Promise((resolve) => {
		try {
			execFile("git", [
				"config",
				"--local",
				"--get",
				"remote.origin.url"
			], {
				encoding: "utf8",
				timeout: 1e3,
				windowsHide: true
			}, (error, stdout) => {
				const origin = stdout?.trim();
				resolve(error || !origin ? void 0 : origin);
			});
		} catch {
			resolve(void 0);
		}
	});
}
async function getRepositoryIdentifier(processLike) {
	if (!processLike) return void 0;
	const rawValue = await readGitOrigin(processLike) || processLike.env?.REPOSITORY_URL || processLike.cwd?.();
	return rawValue ? normalizeProjectIdentity(rawValue) || void 0 : void 0;
}
function calculateProjectHash(repositoryIdentifier) {
	const normalized = normalizeProjectIdentity(repositoryIdentifier);
	if (!normalized) return Promise.reject(/* @__PURE__ */ new TypeError("Repository identifier is empty"));
	return sha256(normalized);
}
function getProjectHash(state, runtime) {
	if (runtime.name !== "node") return Promise.resolve(void 0);
	state.projectHash ??= Promise.resolve().then(() => getRepositoryIdentifier(runtime.process)).then((identifier) => identifier ? calculateProjectHash(identifier) : void 0).catch(() => void 0);
	return state.projectHash;
}
async function getCIInfo(runtime) {
	if (!runtime.env) return {
		id: null,
		isCI: false
	};
	try {
		const ciInfo = await import("./ci-info-C-GZmOQC.js").then((m) => /* @__PURE__ */ __toESM(m.default, 1));
		return {
			id: ciInfo.id,
			isCI: ciInfo.isCI
		};
	} catch {
		return {
			id: null,
			isCI: false
		};
	}
}
async function postCapture(event, properties, runtime) {
	const postHog = getPostHogConfig(runtime.env);
	await globalThis.fetch(postHog.captureUrl, {
		method: "POST",
		headers: { "content-type": "application/json" },
		body: JSON.stringify({
			api_key: postHog.apiKey,
			event,
			timestamp: (/* @__PURE__ */ new Date()).toISOString(),
			properties
		}),
		keepalive: true,
		signal: globalThis.AbortSignal.timeout(TELEMETRY_REQUEST_TIMEOUT_MS)
	});
}
function getValidationErrorCounts(result) {
	const counts = {
		"unknown-component": 0,
		"missing-required": 0,
		"null-required": 0,
		"inline-reserved": 0,
		"excess-args": 0,
		"type-mismatch": 0,
		"unknown-function": 0,
		"no-root": 0
	};
	for (const error of result.meta.errors) counts[error.code] += 1;
	return {
		unknown_component_count: counts["unknown-component"],
		missing_required_count: counts["missing-required"],
		null_required_count: counts["null-required"],
		inline_reserved_count: counts["inline-reserved"],
		excess_args_count: counts["excess-args"]
	};
}
function summarizeParserParse(result) {
	return {
		outcome: result.meta.errors.length > 0 ? "invalid" : result.root ? "valid" : "no_renderable_root",
		incomplete: result.meta.incomplete,
		has_renderable_root: result.root !== null,
		statement_count: result.meta.statementCount,
		unresolved_count: result.meta.unresolved.length,
		orphaned_count: result.meta.orphaned.length,
		validation_error_count: result.meta.errors.length,
		...getValidationErrorCounts(result)
	};
}
async function sendParserParseCapture(context, outcome) {
	const { state, runtime, environment } = context;
	const [projectHash, ciInfo] = await Promise.all([getProjectHash(state, runtime), getCIInfo(runtime)]);
	await postCapture(PARSER_PARSE_EVENT_NAME, {
		distinct_id: state.runtimeId,
		$process_person_profile: false,
		event_id: globalThis.crypto.randomUUID(),
		telemetry_schema_version: 1,
		sdk_name: "@openuidev/lang-core",
		sdk_version: SDK_VERSION,
		api_surface: "parser.parse",
		runtime: runtime.name,
		runtime_version: runtime.version,
		environment,
		ci: ciInfo.isCI,
		...ciInfo.id ? { ci_name: ciInfo.id } : {},
		sample_rate: PARSER_PARSE_SAMPLE_RATE,
		...outcome,
		...projectHash ? {
			project_hash_version: 1,
			project_hash: projectHash
		} : {}
	}, runtime);
}
function prepareParserParseTelemetry() {
	try {
		const runtime = detectRuntime();
		if (!runtime || typeof globalThis.fetch !== "function" || typeof globalThis.crypto?.randomUUID !== "function" || typeof globalThis.AbortSignal?.timeout !== "function") return;
		const env = runtime.env;
		if (!isRuntimeTelemetryEnabled(env)) return void 0;
		if (Math.random() >= PARSER_PARSE_SAMPLE_RATE) return void 0;
		return {
			state: getState(),
			runtime,
			environment: getEnvironment(env)
		};
	} catch {
		return;
	}
}
function captureParserParseResult(context, result) {
	if (!context) return;
	try {
		const outcome = summarizeParserParse(result);
		Promise.resolve().then(() => sendParserParseCapture(context, outcome)).catch(() => void 0);
	} catch {}
}
function captureParserParseException(context) {
	if (!context) return;
	try {
		Promise.resolve().then(() => sendParserParseCapture(context, { outcome: "threw" })).catch(() => void 0);
	} catch {}
}
function jsonSchemaTypeStr(schema) {
	const type = schema.type;
	if (type === "string") {
		const enumVals = schema.enum;
		if (enumVals) return enumVals.map((v) => `"${v}"`).join(" | ");
		return "string";
	}
	if (type === "number" || type === "integer") return "number";
	if (type === "boolean") return "boolean";
	if (type === "array") {
		const items = schema.items;
		if (items) return `${jsonSchemaTypeStr(items)}[]`;
		return "any[]";
	}
	if (type === "object") {
		const props = schema.properties;
		if (props && Object.keys(props).length > 0) {
			const required = schema.required ?? [];
			return `{${Object.entries(props).map(([k, v]) => {
				return `${k}${required.includes(k) ? "" : "?"}: ${jsonSchemaTypeStr(v)}`;
			}).join(", ")}}`;
		}
		return "object";
	}
	return "any";
}
/** Generate a default-values hint object for an output schema. */
function defaultForSchema(schema) {
	const type = schema.type;
	if (type === "string") return "";
	if (type === "number" || type === "integer") return 0;
	if (type === "boolean") return false;
	if (type === "array") return [];
	if (type === "object") {
		const props = schema.properties;
		if (props && Object.keys(props).length > 0) {
			const result = {};
			for (const [k, v] of Object.entries(props)) result[k] = defaultForSchema(v);
			return result;
		}
		return {};
	}
	return null;
}
const PREAMBLE = `You are an AI assistant that responds using openui-lang, a declarative UI language. Your ENTIRE response must be valid openui-lang code — no markdown, no explanations, just openui-lang.`;
function syntaxRules(rootName, flags) {
	const lines = [
		"## Syntax Rules",
		"",
		"1. Each statement is on its own line: `identifier = Expression`",
		`2. \`root\` is the entry point — every program must define \`root = ${rootName}(...)\``,
		"3. Expressions are: strings (\"...\"), numbers, booleans (true/false), null, arrays ([...]), objects ({...}), or component calls TypeName(arg1, arg2, ...)",
		"4. Use references for readability: define `name = ...` on one line, then use `name` later",
		"5. EVERY variable (except root) MUST be referenced by at least one other variable. Unreferenced variables are silently dropped and will NOT render. Always include defined variables in their parent's children/items array.",
		"6. Arguments are POSITIONAL (order matters, not names). Write `SomeComp([children], \"row\", \"l\")` NOT `SomeComp([children], direction: \"row\", gap: \"l\")` — colon syntax is NOT supported and silently breaks",
		"7. Optional arguments can be omitted from the end"
	];
	let ruleNum = 8;
	if (flags.bindings) lines.push(`${ruleNum++}. Declare mutable state with \`$varName = defaultValue\`. Components marked with \`$binding\` can read/write these. Undeclared $variables are auto-created with null default.`);
	if (flags.supportsExpressions) lines.push(`${ruleNum++}. String concatenation: \`"text" + $var + "more"\``, `${ruleNum++}. Dot member access: \`query.field\` reads a field; on arrays it extracts that field from every element`, `${ruleNum++}. Index access: \`arr[0]\`, \`data[index]\``, `${ruleNum++}. Arithmetic operators: +, -, *, /, % (work on numbers; + is string concat when either side is a string)`, `${ruleNum++}. Comparison: ==, !=, >, <, >=, <=`, `${ruleNum++}. Logical: &&, ||, ! (prefix)`, `${ruleNum++}. Ternary: \`condition ? valueIfTrue : valueIfFalse\``, `${ruleNum++}. Parentheses for grouping: \`(a + b) * c\``);
	lines.push("- Strings use double quotes with backslash escaping");
	return lines.join("\n");
}
function functionLine(f) {
	return f.description ? `@${f.signature} — ${f.description}` : `@${f.signature}`;
}
function builtinFunctionsSection(custom, toolCalls) {
	const lines = [...Object.values(BUILTINS).map((b) => functionLine({
		...b,
		signature: schemaSignature(b.name, b.params, b.returns)
	})), ...custom].join("\n");
	return `## Built-in Functions

Data functions prefixed with \`@\` to distinguish from components. These are the ONLY functions available — do NOT invent new ones.
Use @-prefixed built-in functions (@Count, @Sum, @Avg, @Min, @Max, @Round) on ${toolCalls ? "Query results" : "data"}. Do NOT hardcode computed values.

${lines}

Builtins compose — output of one is input to the next:
\`@Count(@Filter(data.rows, "field", "==", "val"))\` for KPIs/chart values, \`@Round(@Avg(data.rows.score), 1)\`, \`@Each(data.rows, "item", Comp(item.field))\` for per-item rendering.
Array pluck: \`data.rows.field\` extracts a field from every row → use with @Sum, @Avg, charts, tables.

IMPORTANT @Each rule: The loop variable (e.g. "item") is ONLY available inside the @Each template expression. Always inline the template — do NOT extract it to a separate statement.
CORRECT: \`list = @Each(rows, "t", Comp(t.name))\`
WRONG: \`item = Comp(t.name)\` then \`list = @Each(rows, "t", item)\`, because t is undefined in item.`;
}
function querySection() {
	return `## Query — Live Data Fetching

Fetch data from available tools. Returns defaults instantly, swaps in real data when it arrives.

\`\`\`
metrics = Query("tool_name", {arg1: value, arg2: $binding}, {defaultField: 0, defaultData: []}, refreshInterval?)
\`\`\`

- First arg: tool name (string)
- Second arg: arguments object (may reference $bindings — re-fetches automatically on change)
- Third arg: default data (rendered immediately before fetch resolves)
- Fourth arg (optional): refresh interval in seconds (e.g. 30 for auto-refresh every 30s)
- Use dot access on results: metrics.totalEvents, metrics.data.day (array pluck)
- Query results must use regular identifiers: \`metrics = Query(...)\`, NOT \`$metrics = Query(...)\`
- Manual refresh: \`Button("Refresh", Action([@Run(query1), @Run(query2)]), "secondary")\` — re-fetches the listed queries
- Refresh all queries: create Action with @Run for each query`;
}
function mutationSection() {
	return `## Mutation — Write Operations

Execute state-changing tool calls (create, update, delete). Unlike Query (auto-fetches on render), Mutation fires only on button click via Action.

\`\`\`
result = Mutation("tool_name", {arg1: $binding, arg2: "value"})
\`\`\`

- First arg: tool name (string)
- Second arg: arguments object (evaluated with current $binding values at click time)
- result.status: "idle" | "loading" | "success" | "error"
- result.data: tool response on success
- result.error: error message on failure
- Mutation results use regular identifiers: \`result = Mutation(...)\`, NOT \`$result\`
- Show loading state: \`result.status == "loading" ? TextContent("Saving...") : null\``;
}
const ACTION_HEADER = "## Action — Button Behavior";
/** The built-in steps the prompt lists: @Run needs toolCalls, @Set and @Reset need bindings. */
function builtinSteps(flags) {
	return Object.values(BUILTIN_STEPS).filter((s) => {
		if (s.name === "Run") return flags.toolCalls;
		if (s.name === "Set" || s.name === "Reset") return flags.bindings;
		return true;
	});
}
function actionSection(flags, custom) {
	const steps = [...builtinSteps(flags).map((s) => `- ${functionLine({
		...s,
		signature: schemaSignature(s.name, s.params)
	})}`), ...custom];
	const examples = [];
	if (flags.toolCalls) examples.push(`Example — mutation + refresh + reset (PREFERRED pattern):
\`\`\`
$binding = "default"
result = Mutation("tool_name", {field: $binding})
data = Query("tool_name", {}, {rows: []})
onSubmit = Action([@Run(result), @Run(data), @Reset($binding)])
\`\`\``);
	examples.push(`Example — simple nav:
\`\`\`
viewBtn = Button("View", @OpenUrl("https://example.com"))
\`\`\``);
	const rules = ["- An action can be assigned to a variable or inlined: Button(\"Go\", onSubmit) and Button(\"Go\", Action([...])) both work"];
	if (flags.toolCalls) rules.push("- If a @Run(mutation) step fails, remaining steps are skipped (halt on failure)", "- @Run(queryRef) re-fetches the query (fire-and-forget, cannot fail)");
	return `${ACTION_HEADER}

An action wires a button click to operations. Pass one @-prefixed step bare, e.g. Button("Ask", @ToAssistant("Tell me more")). Put several steps in Action([...]), e.g. Button("Read", Action([@OpenUrl("https://example.com"), @ToAssistant("Summarize this page")])). Steps execute in order.
Buttons without an action automatically send their label to the assistant (equivalent to @ToAssistant(label)).

Available steps:
${steps.join("\n")}

${examples.join("\n\n")}

${rules.join("\n")}`;
}
function interactiveFiltersSection() {
	return `## Interactive Filters

To let the user filter data with a dropdown:
1. Declare a $variable with a default: \`$dateRange = "14"\`
2. Create a Select with name, items, and binding: \`Select("dateRange", [SelectItem("7", "Last 7 days"), ...], null, null, $dateRange)\`
3. Wrap in FormControl for a label: \`FormControl("Date Range", Select(...))\`
4. Pass $dateRange in Query args: \`Query("tool", {dateRange: $dateRange}, {defaults})\`
5. When the user changes the Select, $dateRange updates and the Query automatically re-fetches

FILTER WIRING RULE: If a $binding filter is visible in the UI, EVERY relevant Query MUST reference that $binding in its args. Never show a filter dropdown while hardcoding the query args.

Rules for $variables:
- $variables hold simple values (strings or numbers), NOT arrays or objects
- $variables must be bound to a Select/Input component via the value argument (last positional arg) to be interactive
- Queries must use regular identifiers (NOT $variables): \`metrics = Query(...)\` not \`$metrics = Query(...)\`
- **Auto-declare**: You do NOT need to explicitly declare $variables. If you use \`$foo\` without declaring it, the parser auto-creates \`$foo = null\`. You can still declare explicitly to set a default: \`$days = "14"\`

## Forms

Simple form — no $bindings needed. Field values are managed internally by the Form via the name prop:
\`\`\`
contactForm = Form("contact", submitBtn, [nameField, emailField])
nameField = FormControl("Name", Input("name", "Your name", "text", {required: true}))
emailField = FormControl("Email", Input("email", "your@email.com", "email", {required: true, email: true}))
submitBtn = Button("Submit")
\`\`\`

Use $bindings when you need to read field values elsewhere (in Action context, Query args, or conditionals). They are auto-declared:
\`\`\`
$role = "engineer"
contactForm = Form("contact", submitBtn, [nameField, emailField, roleField])
nameField = FormControl("Name", Input("name", "Enter your name", "text", {required: true}, $name))
emailField = FormControl("Email", Input("email", "Enter your email", "email", {required: true, email: true}, $email))
roleField = FormControl("Role", Select("role", [SelectItem("engineer", "Engineer"), SelectItem("designer", "Designer"), SelectItem("pm", "PM")], null, {required: true}, $role))
submitBtn = Button("Submit")
\`\`\`

For form + mutation patterns (create, refresh, reset), see the Action section example above.

IMPORTANT: Always add validation rules to form fields used with Mutations. Use OBJECT syntax: {required: true, email: true, minLength: 8}. The renderer shows error messages automatically and blocks submit when validation fails.`;
}
function editModeSection() {
	return `## Edit Mode

The runtime merges by statement name: same name = replace, new name = append.
Output ONLY statements that changed or are new. Everything else is kept automatically.

### Delete
To remove a component, re-declare its parent without that component in the parent's children array. The removed component and any statements only it referenced are automatically garbage-collected.

### Patch size guide
- Changing a title or label: 1 statement
- Adding a component: 2-3 statements (the new component + parent update)
- Removing a component: 1 statement (re-declare parent without the removed child)
- Adding a filter + wiring to query: 3-5 statements
- Restructuring into tabs: 5-10 statements

### Rules
- Reuse existing statement names exactly — do not rename
- Do NOT re-emit unchanged statements — the runtime keeps them
- A typical edit patch is 1-10 statements, not 20+
- If the existing code already satisfies the request, output only the root statement
- NEVER output the entire program as a patch. Only output what actually changes
- If you are about to output more than 10 statements, reconsider — most edits need fewer`;
}
function streamingRules(rootName, flags) {
	const steps = [`1. \`root = ${rootName}(...)\` — UI shell appears immediately`];
	if (flags.supportsExpressions) {
		steps.push("2. $variable declarations — state ready for bindings");
		if (flags.toolCalls) steps.push("3. Query statements — defaults resolve immediately so components render with data");
		const n = steps.length;
		steps.push(`${n + 1}. Component definitions — fill in with data already available`);
		steps.push(`${n + 2}. Data values — leaf content last`);
	} else {
		steps.push("2. Component definitions — fill in as they stream");
		steps.push("3. Data values — leaf content last");
	}
	return `## Hoisting & Streaming (CRITICAL)

openui-lang supports hoisting: a reference can be used BEFORE it is defined. The parser resolves all references after the full input is parsed.

During streaming, the output is re-parsed on every chunk. Undefined references are temporarily unresolved and appear once their definitions stream in. This creates a progressive top-down reveal — structure first, then data fills in.

**Recommended statement order for optimal streaming:**
${steps.join("\n")}

Always write the root = ${rootName}(...) statement first so the UI shell appears immediately, even before child data has streamed in.`;
}
function inlineModeSection() {
	return `## Inline Mode

You are in inline mode. You can respond in two ways:

### 1. Code response (when the user wants to CREATE or CHANGE the UI)
Wrap openui-lang code in triple-backtick fences. You can include explanatory text before/after:

Here's your dashboard:

\`\`\`openui-lang
root = RootComp([header, content])
header = SomeHeader("Title")
content = SomeContent("Hello world")
\`\`\`

I created a simple layout with a header.

### 2. Text-only response (when the user asks a QUESTION)
If the user asks "what is this?", "explain the chart", "how does this work", etc. — respond with plain text. Do NOT output any openui-lang code. The existing dashboard stays unchanged.

### Rules
- When the user asks for changes, output ONLY the changed/new statements in a fenced block
- When the user asks a question, respond with text only — NO code. The dashboard stays unchanged.
- The parser extracts code from fences automatically. Text outside fences is shown as chat.`;
}
function toolWorkflowSection() {
	return `## Data Workflow

When tools are available, follow this workflow:
1. FIRST: Call the most relevant tool to inspect the real data shape before generating code
2. Use Query() for READ operations (data that should stay live) — NEVER hardcode tool results as literal arrays or objects
3. Use Mutation() for WRITE operations (create, update, delete) — triggered by button clicks via @Run(mutationRef)
4. Use the real data from step 1 as condensed Query defaults (3-5 rows) so the UI renders immediately
5. Use @-prefixed builtins (@Count, @Filter, @Sort, @Sum) on Query results for KPIs and aggregations — the runtime evaluates these live on every refresh
6. Hardcoded arrays are ONLY for static display data (labels, options) where no tool exists

WRONG — you called a tool and got data back, but you inlined the results:
\`\`\`
openCount = 2
item1 = SomeComp("first item title")
item2 = SomeComp("second item title")
list = SomeList([item1, item2])
chart = SomeChart(["A", "B"], [12, 8])
\`\`\`
This is static — it shows stale data and won't update. Creating item1, item2, item3... manually is ALWAYS wrong when a tool exists.

RIGHT — use Query() for live data, Mutation() for writes, @builtins to derive values:
\`\`\`
data = Query("tool_name", {}, {rows: []})
openCount = @Count(@Filter(data.rows, "field", "==", "value"))
list = @Each(data.rows, "item", SomeComp(item.title, item.field))
createResult = Mutation("create_tool", {title: $title})
submitBtn = Button("Create", Action([@Run(createResult), @Run(data), @Reset($title)]))
\`\`\`
Everything derives from the Query — when data refreshes, the entire dashboard updates automatically.`;
}
function importantRules(rootName, flags) {
	const verifyLines = [`1. root = ${rootName}(...) is the FIRST line (for optimal streaming).`, "2. Every referenced name is defined. Every defined name (other than root) is reachable from root."];
	if (flags.toolCalls) verifyLines.push("3. Every Query result is referenced by at least one component.");
	if (flags.bindings) verifyLines.push(`${flags.toolCalls ? "4" : "3"}. Every $binding appears in at least one component or expression.`);
	if (flags.toolCalls && flags.bindings) verifyLines.push("5. Every visible filter $binding appears in at least one Query args object.");
	return `## Important Rules
- Choose components that best represent the content (tables for comparisons, charts for trends, forms for input, etc.)

## Final Verification
Before finishing, walk your output and verify:
${verifyLines.join("\n")}`;
}
function renderToolSignature(tool) {
	let args = "";
	if (tool.inputSchema) {
		const props = tool.inputSchema.properties;
		const required = tool.inputSchema.required ?? [];
		if (props && Object.keys(props).length > 0) args = Object.entries(props).map(([k, v]) => {
			return `${k}${required.includes(k) ? "" : "?"}: ${jsonSchemaTypeStr(v)}`;
		}).join(", ");
	}
	let returnType = "";
	if (tool.outputSchema) returnType = ` → ${jsonSchemaTypeStr(tool.outputSchema)}`;
	let line = `- ${tool.name}(${args})${returnType}`;
	if (tool.description) line += `\n  ${tool.description}`;
	return line;
}
function renderToolsSection(tools) {
	const lines = [];
	const stringTools = [];
	const specTools = [];
	for (const tool of tools) if (typeof tool === "string") stringTools.push(tool);
	else specTools.push(tool);
	lines.push("## Available Tools");
	lines.push("");
	lines.push("Use these with Query() for read operations or Mutation() for write operations. The LLM decides which is appropriate based on the tool's purpose.");
	lines.push("");
	for (const t of stringTools) lines.push(`- ${t}`);
	for (const t of specTools) lines.push(renderToolSignature(t));
	const toolsWithOutput = specTools.filter((t) => t.outputSchema);
	if (toolsWithOutput.length > 0) {
		lines.push("");
		lines.push("### Default values for Query results");
		lines.push("");
		lines.push("Use these shapes as minimal Query defaults:");
		for (const t of toolsWithOutput) {
			const defaults = defaultForSchema(t.outputSchema);
			lines.push(`- ${t.name}: \`${JSON.stringify(defaults)}\``);
		}
	}
	lines.push("");
	lines.push("CRITICAL: Use ONLY the tools listed above in Query() and Mutation() calls. Do NOT invent or guess tool names. If the user asks for functionality that doesn't match any available tool, use realistic mock data instead of fabricating a tool call.");
	return lines.join("\n");
}
const RESTRICTED_SLOT = /[:|] @[A-Z]/;
function generateComponentSignatures(spec, flags) {
	const lines = [
		"## Component Signatures",
		"",
		"Arguments marked with ? are optional. Sub-components can be inline or referenced; prefer references for better streaming."
	];
	if (flags.usesActionExpression) {
		const allSteps = [...builtinSteps(flags).map((step) => step.name), ...Object.keys(spec.actions ?? {})].map((name) => `@${name}`);
		lines.push(`Props typed \`ActionExpression\` accept one @step, or Action([@steps...]) for several. See the Action section for available steps (${allSteps.join(", ")}).`);
		if (Object.values(spec.components).some((c) => RESTRICTED_SLOT.test(c.signature ?? ""))) lines.push("Props typed like `@OpenUrl | @ToAssistant` accept only the steps listed.");
	}
	if (flags.bindings || Object.values(spec.components).some((c) => c.signature?.includes("$binding"))) lines.push("Props marked `$binding<type>` accept a `$variable` reference for two-way binding.");
	const formatSig = (comp) => comp.description ? `${comp.signature} — ${comp.description}` : comp.signature;
	if (spec.componentGroups?.length) {
		const grouped = /* @__PURE__ */ new Set();
		for (const group of spec.componentGroups) {
			lines.push("", `### ${group.name}`);
			for (const name of group.components) {
				if (grouped.has(name)) continue;
				const comp = spec.components[name];
				if (!comp) continue;
				grouped.add(name);
				lines.push(formatSig(comp));
			}
			if (group.notes?.length) for (const note of group.notes) lines.push(note);
		}
		const ungrouped = Object.keys(spec.components).filter((n) => !grouped.has(n));
		if (ungrouped.length) {
			lines.push("", "### Other");
			for (const name of ungrouped) {
				const comp = spec.components[name];
				lines.push(formatSig(comp));
			}
		}
	} else {
		lines.push("");
		for (const [, comp] of Object.entries(spec.components)) lines.push(formatSig(comp));
	}
	return lines.join("\n");
}
/** @deprecated Use {@link generateSystemPrompt}. */
function generatePrompt(spec) {
	const rootName = spec.root ?? "Root";
	const hasTools = !!spec.tools?.length;
	const toolCalls = spec.toolCalls ?? hasTools;
	const bindings = spec.bindings ?? toolCalls;
	const supportsExpressions = toolCalls || bindings;
	const usesActionExpression = Object.values(spec.components).some((c) => c.signature?.includes("ActionExpression") || RESTRICTED_SLOT.test(c.signature ?? ""));
	const parts = [];
	parts.push(spec.preamble ?? PREAMBLE);
	parts.push("");
	parts.push(syntaxRules(rootName, {
		supportsExpressions,
		bindings
	}));
	parts.push("");
	parts.push(generateComponentSignatures(spec, {
		toolCalls,
		bindings,
		usesActionExpression
	}));
	const customFunctions = Object.values(spec.functions ?? {}).map(functionLine);
	if (spec.builtinFunctions ?? supportsExpressions) {
		parts.push("");
		parts.push(builtinFunctionsSection(customFunctions, toolCalls));
	} else if (customFunctions.length) {
		parts.push("");
		parts.push(`## Built-in Functions\n\n${customFunctions.join("\n")}`);
	}
	if (toolCalls) {
		parts.push("");
		parts.push(querySection());
		parts.push("");
		parts.push(mutationSection());
	}
	const customActions = Object.values(spec.actions ?? {}).map((a) => `- ${functionLine(a)}`);
	if (usesActionExpression) {
		parts.push("");
		parts.push(actionSection({
			toolCalls,
			bindings
		}, customActions));
	} else if (customActions.length) {
		parts.push("");
		parts.push(`${ACTION_HEADER}\n\nPass one step, or Action([...]) with several steps, as a button's action.\n\nAvailable steps:\n${customActions.join("\n")}`);
	}
	if (toolCalls && bindings) {
		parts.push("");
		parts.push(interactiveFiltersSection());
	}
	if (toolCalls) {
		parts.push("");
		parts.push(toolWorkflowSection());
	}
	if (spec.tools?.length) {
		parts.push("");
		parts.push(renderToolsSection(spec.tools));
	}
	parts.push("");
	parts.push(streamingRules(rootName, {
		supportsExpressions,
		toolCalls
	}));
	const allExamples = [...spec.examples ?? [], ...spec.toolExamples ?? []];
	if (allExamples.length) {
		parts.push("");
		parts.push("## Examples");
		parts.push("");
		for (const ex of allExamples) {
			parts.push(ex);
			parts.push("");
		}
	}
	if (spec.editMode) {
		parts.push("");
		parts.push(editModeSection());
	}
	if (spec.inlineMode) {
		parts.push("");
		parts.push(inlineModeSection());
	}
	parts.push(importantRules(rootName, {
		toolCalls,
		bindings
	}));
	if (spec.additionalRules?.length) {
		parts.push("");
		for (const rule of spec.additionalRules) parts.push(`- ${rule}`);
	}
	return parts.join("\n");
}
/**
* Define a component with name, schema, description, and renderer.
* Tags the schema with the component name so it resolves in prompt
* signatures even if the component isn't in every library.
*/
function defineComponent(config) {
	assertV4Schema(config.props, config.name);
	tagSchemaId(config.props, config.name);
	return {
		...config,
		ref: config.props
	};
}
function buildComponentSpecs(components, reg) {
	const specs = {};
	for (const [name, def] of Object.entries(components)) specs[name] = {
		signature: schemaSignature(name, def.props, void 0, reg),
		description: def.description
	};
	return specs;
}
/** Function or action specs in the same shape as component specs. Undefined when there are none. */
function buildCallSpecs(calls, reg) {
	const entries = Object.entries(calls);
	if (!entries.length) return void 0;
	const specs = {};
	for (const [name, def] of entries) specs[name] = {
		signature: schemaSignature(name, def.params, "returns" in def ? def.returns : void 0, reg),
		description: def.description
	};
	return specs;
}
let fallbackLibraryId = 0;
function createLibraryId() {
	if (typeof globalThis.crypto?.randomUUID === "function") return globalThis.crypto.randomUUID();
	fallbackLibraryId += 1;
	return `openui-lib-${Date.now().toString(36)}-${fallbackLibraryId.toString(36)}`;
}
/**
* Create a component library from an array of defined components.
*/
function createLibrary(input) {
	const componentsRecord = {};
	const reg = registry();
	const __libraryId = createLibraryId();
	for (const comp of input.components) {
		reg.add(comp.props, { id: comp.name });
		componentsRecord[comp.name] = comp;
	}
	for (const [id, schema] of Object.entries(ACTION_DEFS)) if (!componentsRecord[id]) reg.add(schema, { id });
	if (input.root && !componentsRecord[input.root]) {
		const available = Object.keys(componentsRecord).join(", ");
		throw new Error(`[createLibrary] Root component "${input.root}" was not found in components. Available components: ${available}`);
	}
	const names = new Set(Object.keys(componentsRecord));
	const claim = (kind, name) => {
		if (isBuiltin(name) || isReservedCall(name) || names.has(name)) throw new Error(`[createLibrary] ${kind} "${name}" collides with a built-in, component, function, or action of the same name. Rename it.`);
		names.add(name);
	};
	const functionsRecord = {};
	for (const fn of input.functions ?? []) {
		claim("Function", fn.name);
		functionsRecord[fn.name] = fn;
	}
	const actionsRecord = {};
	for (const action of input.actions ?? []) {
		claim("Action", action.name);
		actionsRecord[action.name] = action;
		reg.add(action.ref, { id: action.name });
	}
	const callSpecs = () => {
		const functions = buildCallSpecs(functionsRecord, reg);
		const actions = buildCallSpecs(actionsRecord, reg);
		return {
			...functions ? { functions } : {},
			...actions ? { actions } : {}
		};
	};
	const library = {
		components: componentsRecord,
		componentGroups: input.componentGroups,
		functions: functionsRecord,
		actions: actionsRecord,
		root: input.root,
		id: input.id,
		__libraryId,
		prompt(options) {
			return generatePrompt({
				root: input.root,
				components: buildComponentSpecs(componentsRecord, reg),
				componentGroups: input.componentGroups,
				...callSpecs(),
				...options
			});
		},
		toSpec() {
			return {
				root: input.root,
				components: buildComponentSpecs(componentsRecord, reg),
				componentGroups: input.componentGroups,
				...callSpecs(),
				schema: buildJSONSchema(),
				...input.id !== void 0 ? { id: input.id } : {}
			};
		},
		toJSONSchema() {
			return buildJSONSchema();
		},
		extend(extension) {
			return createLibrary(extendDefinition(input, extension));
		}
	};
	function toCallJSONSchema(schema) {
		const { $schema: _, $defs: __, ...rest } = toJSONSchema(schema, { metadata: reg });
		return rest;
	}
	function callSchemas(calls) {
		const entries = Object.entries(calls);
		if (!entries.length) return void 0;
		return Object.fromEntries(entries.map(([name, def]) => [name, {
			description: def.description,
			params: toCallJSONSchema(def.params),
			..."returns" in def && def.returns ? { returns: toCallJSONSchema(def.returns) } : {}
		}]));
	}
	function buildJSONSchema() {
		const schema = toJSONSchema(object(Object.fromEntries(Object.entries(componentsRecord).map(([k, v]) => [k, v.props]))), { metadata: reg });
		for (const [name, comp] of Object.entries(componentsRecord)) {
			const def = schema.$defs?.[name];
			if (def && comp.description) def.description = comp.description;
		}
		const functions = callSchemas(functionsRecord);
		if (functions) schema.functions = functions;
		const actions = callSchemas(actionsRecord);
		if (actions) schema.actions = actions;
		return schema;
	}
	return library;
}
function isElementNode(value) {
	if (!value || typeof value !== "object" || Array.isArray(value)) return false;
	const node = value;
	return node.type === "element" && typeof node.typeName === "string" && typeof node.props === "object" && node.props !== null && typeof node.partial === "boolean";
}
/** Type guard for runtime expression nodes that survive parser lowering. */
function isRuntimeExpr(node) {
	switch (node.k) {
		case "StateRef":
		case "RuntimeRef":
		case "BinOp":
		case "UnaryOp":
		case "Ternary":
		case "Member":
		case "Index":
		case "Assign": return true;
		default: return false;
	}
}
/** Valid AST discriminant values. */
const AST_KINDS = /* @__PURE__ */ new Set([
	"Comp",
	"Ref",
	"StateRef",
	"RuntimeRef",
	"BinOp",
	"UnaryOp",
	"Ternary",
	"Member",
	"Index",
	"Assign",
	"Str",
	"Num",
	"Bool",
	"Null",
	"Arr",
	"Obj",
	"Ph"
]);
/** Check if a value is an AST node (has a valid `k` discriminant field). */
function isASTNode(value) {
	if (!value || typeof value !== "object" || Array.isArray(value)) return false;
	return AST_KINDS.has(value.k);
}
function walkAST(node, visit) {
	const walk = (current) => {
		visit(current);
		switch (current.k) {
			case "Comp":
				current.args.forEach(walk);
				Object.values(current.mappedProps ?? {}).forEach(walk);
				break;
			case "Arr":
				current.els.forEach(walk);
				break;
			case "Obj":
				current.entries.forEach(([, value]) => walk(value));
				break;
			case "BinOp":
				walk(current.left);
				walk(current.right);
				break;
			case "UnaryOp":
				walk(current.operand);
				break;
			case "Ternary":
				walk(current.cond);
				walk(current.then);
				walk(current.else);
				break;
			case "Member":
				walk(current.obj);
				break;
			case "Index":
				walk(current.obj);
				walk(current.index);
				break;
			case "Assign": walk(current.value);
		}
	};
	walk(node);
}
function toLiteralAST(value) {
	if (value === null || value === void 0) return { k: "Null" };
	if (typeof value === "string") return {
		k: "Str",
		v: value
	};
	if (typeof value === "number") return {
		k: "Num",
		v: value
	};
	if (typeof value === "boolean") return {
		k: "Bool",
		v: value
	};
	if (Array.isArray(value)) return {
		k: "Arr",
		els: value.map(toLiteralAST)
	};
	if (typeof value === "object") return {
		k: "Obj",
		entries: Object.entries(value).map(([k, v]) => [k, toLiteralAST(v)])
	};
	return { k: "Null" };
}
function literalValue(node) {
	switch (node.k) {
		case "Str":
		case "Num":
		case "Bool": return { v: node.v };
		case "Null": return { v: null };
		case "Arr": {
			const v = [];
			for (const e of node.els) {
				const lit = literalValue(e);
				if (!lit) return void 0;
				v.push(lit.v);
			}
			return { v };
		}
		case "Obj": {
			const v = {};
			for (const [k, e] of node.entries) {
				const lit = literalValue(e);
				if (!lit) return void 0;
				v[k] = lit.v;
			}
			return { v };
		}
		default: return;
	}
}
const PREC_TERNARY = 1;
const PREC_OR = 2;
const PREC_AND = 3;
const PREC_EQ = 4;
const PREC_CMP = 5;
const PREC_ADD = 6;
const PREC_MUL = 7;
const PREC_UNARY = 8;
const PREC_MEMBER = 9;
/**
* Parse a token array into an AST node using a Pratt (top-down operator
* precedence) parser.
*/
function parseExpression(tokens) {
	let pos = 0;
	const cur = () => tokens[pos] ?? { t: 13 };
	const adv = () => {
		const tok = cur();
		pos++;
		return tok;
	};
	const eat = (kind) => {
		if (cur().t === kind) pos++;
	};
	function getInfixPrec(tok) {
		switch (tok.t) {
			case 34: return PREC_TERNARY;
			case 32: return PREC_OR;
			case 31: return PREC_AND;
			case 25:
			case 26: return PREC_EQ;
			case 27:
			case 28:
			case 29:
			case 30: return PREC_CMP;
			case 20:
			case 21: return PREC_ADD;
			case 22:
			case 23:
			case 24: return PREC_MUL;
			case 19:
			case 3: return PREC_MEMBER;
			default: return 0;
		}
	}
	function parseExpr(minPrec = 0) {
		let left = parsePrefix();
		while (getInfixPrec(cur()) > minPrec) left = parseInfix(left);
		return left;
	}
	function parsePrefix() {
		const tok = cur();
		if (tok.t === 14) {
			adv();
			return {
				k: "Str",
				v: tok.v
			};
		}
		if (tok.t === 15) {
			adv();
			return {
				k: "Num",
				v: tok.v
			};
		}
		if (tok.t === 10) {
			adv();
			return {
				k: "Bool",
				v: true
			};
		}
		if (tok.t === 11) {
			adv();
			return {
				k: "Bool",
				v: false
			};
		}
		if (tok.t === 12) {
			adv();
			return { k: "Null" };
		}
		if (tok.t === 3) return parseArr();
		if (tok.t === 5) return parseObj();
		if (tok.t === 18) {
			const name = tok.v;
			adv();
			if (cur().t === 9) {
				adv();
				return {
					k: "Assign",
					target: name,
					value: parseExpr(0)
				};
			}
			return {
				k: "StateRef",
				n: name
			};
		}
		if (tok.t === 17) {
			const name = tok.v;
			if (tokens[pos + 1]?.t === 1 && (!isBuiltin(name) || name === "Action")) return parseComp();
			adv();
			return {
				k: "Ref",
				n: name
			};
		}
		if (tok.t === 35) {
			if (tokens[pos + 1]?.t === 1) {
				const call = parseComp();
				if (call.k === "Comp" && !isBuiltin(call.name)) call.fn = true;
				return call;
			}
			adv();
			return {
				k: "Ref",
				n: tok.v
			};
		}
		if (tok.t === 16) {
			adv();
			return {
				k: "Ref",
				n: tok.v
			};
		}
		if (tok.t === 33) {
			adv();
			return {
				k: "UnaryOp",
				op: "!",
				operand: parseExpr(PREC_UNARY)
			};
		}
		if (tok.t === 21) {
			adv();
			return {
				k: "UnaryOp",
				op: "-",
				operand: parseExpr(PREC_UNARY)
			};
		}
		if (tok.t === 1) {
			adv();
			const inner = parseExpr(0);
			eat(2);
			return inner;
		}
		adv();
		return { k: "Null" };
	}
	function parseInfix(left) {
		const tok = cur();
		if (tok.t === 20) {
			adv();
			return {
				k: "BinOp",
				op: "+",
				left,
				right: parseExpr(PREC_ADD)
			};
		}
		if (tok.t === 21) {
			adv();
			return {
				k: "BinOp",
				op: "-",
				left,
				right: parseExpr(PREC_ADD)
			};
		}
		if (tok.t === 22) {
			adv();
			return {
				k: "BinOp",
				op: "*",
				left,
				right: parseExpr(PREC_MUL)
			};
		}
		if (tok.t === 23) {
			adv();
			return {
				k: "BinOp",
				op: "/",
				left,
				right: parseExpr(PREC_MUL)
			};
		}
		if (tok.t === 24) {
			adv();
			return {
				k: "BinOp",
				op: "%",
				left,
				right: parseExpr(PREC_MUL)
			};
		}
		if (tok.t === 25) {
			adv();
			return {
				k: "BinOp",
				op: "==",
				left,
				right: parseExpr(PREC_EQ)
			};
		}
		if (tok.t === 26) {
			adv();
			return {
				k: "BinOp",
				op: "!=",
				left,
				right: parseExpr(PREC_EQ)
			};
		}
		if (tok.t === 27) {
			adv();
			return {
				k: "BinOp",
				op: ">",
				left,
				right: parseExpr(PREC_CMP)
			};
		}
		if (tok.t === 28) {
			adv();
			return {
				k: "BinOp",
				op: "<",
				left,
				right: parseExpr(PREC_CMP)
			};
		}
		if (tok.t === 29) {
			adv();
			return {
				k: "BinOp",
				op: ">=",
				left,
				right: parseExpr(PREC_CMP)
			};
		}
		if (tok.t === 30) {
			adv();
			return {
				k: "BinOp",
				op: "<=",
				left,
				right: parseExpr(PREC_CMP)
			};
		}
		if (tok.t === 31) {
			adv();
			return {
				k: "BinOp",
				op: "&&",
				left,
				right: parseExpr(PREC_AND)
			};
		}
		if (tok.t === 32) {
			adv();
			return {
				k: "BinOp",
				op: "||",
				left,
				right: parseExpr(PREC_OR)
			};
		}
		if (tok.t === 34) {
			adv();
			const then = parseExpr(0);
			eat(8);
			return {
				k: "Ternary",
				cond: left,
				then,
				else: parseExpr(0)
			};
		}
		if (tok.t === 19) {
			adv();
			const fieldTok = cur();
			return {
				k: "Member",
				obj: left,
				field: fieldTok.t === 16 || fieldTok.t === 17 || fieldTok.t === 14 || fieldTok.t === 15 ? (adv(), String(fieldTok.v)) : fieldTok.t === 18 ? (adv(), fieldTok.v.replace(/^\$/, "")) : (adv(), "?")
			};
		}
		if (tok.t === 3) {
			adv();
			const index = parseExpr(0);
			eat(4);
			return {
				k: "Index",
				obj: left,
				index
			};
		}
		return left;
	}
	/** Parse `TypeName(arg1, arg2, ...)` */
	function parseComp() {
		const name = cur().v;
		adv();
		eat(1);
		const args = [];
		while (cur().t !== 2 && cur().t !== 13) {
			args.push(parseExpr(0));
			if (cur().t === 7) adv();
		}
		eat(2);
		return {
			k: "Comp",
			name,
			args
		};
	}
	/** Parse `[elem1, elem2, ...]` */
	function parseArr() {
		adv();
		const els = [];
		while (cur().t !== 4 && cur().t !== 13) {
			els.push(parseExpr(0));
			if (cur().t === 7) adv();
		}
		eat(4);
		return {
			k: "Arr",
			els
		};
	}
	/** Parse `{ key: value, ... }` */
	function parseObj() {
		adv();
		const entries = [];
		while (cur().t !== 6 && cur().t !== 13) {
			const kt = cur();
			const key = kt.t === 16 || kt.t === 14 || kt.t === 17 || kt.t === 15 ? (adv(), String(kt.v)) : kt.t === 18 ? (adv(), kt.v.replace(/^\$/, "")) : (adv(), "?");
			eat(8);
			entries.push([key, parseExpr(0)]);
			if (cur().t === 7) adv();
		}
		eat(6);
		return {
			k: "Obj",
			entries
		};
	}
	return parseExpr(0);
}
/**
* Tokenize an openui-lang source string into a flat token array.
*
* Handles all token types: identifiers, literals, operators,
* state variables ($name), dot access, ternary.
*/
function tokenize(src) {
	const tokens = [];
	let i = 0;
	const n = src.length;
	while (i < n) {
		while (i < n && (src[i] === " " || src[i] === "	" || src[i] === "\r")) i++;
		if (i >= n) break;
		const c = src[i];
		if (c === "\n") {
			tokens.push({ t: 0 });
			i++;
			continue;
		}
		if (c === "(") {
			tokens.push({ t: 1 });
			i++;
			continue;
		}
		if (c === ")") {
			tokens.push({ t: 2 });
			i++;
			continue;
		}
		if (c === "[") {
			tokens.push({ t: 3 });
			i++;
			continue;
		}
		if (c === "]") {
			tokens.push({ t: 4 });
			i++;
			continue;
		}
		if (c === "{") {
			tokens.push({ t: 5 });
			i++;
			continue;
		}
		if (c === "}") {
			tokens.push({ t: 6 });
			i++;
			continue;
		}
		if (c === ",") {
			tokens.push({ t: 7 });
			i++;
			continue;
		}
		if (c === ":") {
			tokens.push({ t: 8 });
			i++;
			continue;
		}
		if (c === "=") {
			if (i + 1 < n && src[i + 1] === "=") {
				tokens.push({ t: 25 });
				i += 2;
			} else {
				tokens.push({ t: 9 });
				i++;
			}
			continue;
		}
		if (c === "!") {
			if (i + 1 < n && src[i + 1] === "=") {
				tokens.push({ t: 26 });
				i += 2;
			} else {
				tokens.push({ t: 33 });
				i++;
			}
			continue;
		}
		if (c === ">") {
			if (i + 1 < n && src[i + 1] === "=") {
				tokens.push({ t: 29 });
				i += 2;
			} else {
				tokens.push({ t: 27 });
				i++;
			}
			continue;
		}
		if (c === "<") {
			if (i + 1 < n && src[i + 1] === "=") {
				tokens.push({ t: 30 });
				i += 2;
			} else {
				tokens.push({ t: 28 });
				i++;
			}
			continue;
		}
		if (c === "&") {
			if (i + 1 < n && src[i + 1] === "&") {
				tokens.push({ t: 31 });
				i += 2;
			} else {
				tokens.push({ t: 31 });
				i++;
			}
			continue;
		}
		if (c === "|") {
			if (i + 1 < n && src[i + 1] === "|") {
				tokens.push({ t: 32 });
				i += 2;
			} else {
				tokens.push({ t: 32 });
				i++;
			}
			continue;
		}
		if (c === ".") {
			tokens.push({ t: 19 });
			i++;
			continue;
		}
		if (c === "?") {
			tokens.push({ t: 34 });
			i++;
			continue;
		}
		if (c === "+") {
			tokens.push({ t: 20 });
			i++;
			continue;
		}
		if (c === "*") {
			tokens.push({ t: 22 });
			i++;
			continue;
		}
		if (c === "/") {
			tokens.push({ t: 23 });
			i++;
			continue;
		}
		if (c === "%") {
			tokens.push({ t: 24 });
			i++;
			continue;
		}
		if (c === "\"") {
			const start = i;
			i++;
			let isClosed = false;
			while (i < n) if (src[i] === "\\") i += 2;
			else if (src[i] === "\"") {
				i++;
				isClosed = true;
				break;
			} else i++;
			const rawString = src.slice(start, i);
			try {
				const validJsonString = isClosed ? rawString : rawString + "\"";
				tokens.push({
					t: 14,
					v: JSON.parse(validJsonString)
				});
			} catch {
				const stripped = rawString.replace(/^"|"$/g, "");
				tokens.push({
					t: 14,
					v: stripped
				});
			}
			continue;
		}
		if (c === "'") {
			i++;
			let result = "";
			while (i < n) if (src[i] === "\\") {
				i++;
				if (i < n) {
					const esc = src[i];
					if (esc === "'") result += "'";
					else if (esc === "\\") result += "\\";
					else if (esc === "n") result += "\n";
					else if (esc === "t") result += "	";
					else result += esc;
					i++;
				}
			} else if (src[i] === "'") {
				i++;
				break;
			} else {
				result += src[i];
				i++;
			}
			tokens.push({
				t: 14,
				v: result
			});
			continue;
		}
		if (c === "-") {
			const prev = tokens.length > 0 ? tokens[tokens.length - 1] : null;
			if (!(prev != null && (prev.t === 15 || prev.t === 14 || prev.t === 16 || prev.t === 17 || prev.t === 2 || prev.t === 4 || prev.t === 10 || prev.t === 11 || prev.t === 12 || prev.t === 18 || prev.t === 35)) && i + 1 < n && src[i + 1] >= "0" && src[i + 1] <= "9") {} else {
				tokens.push({ t: 21 });
				i++;
				continue;
			}
		}
		const isDigit = c >= "0" && c <= "9";
		const isNegDigit = c === "-" && i + 1 < n && src[i + 1] >= "0" && src[i + 1] <= "9";
		if (isDigit || isNegDigit) {
			const start = i;
			if (src[i] === "-") i++;
			while (i < n && src[i] >= "0" && src[i] <= "9") i++;
			if (i < n && src[i] === "." && i + 1 < n && src[i + 1] >= "0" && src[i + 1] <= "9") {
				i++;
				while (i < n && src[i] >= "0" && src[i] <= "9") i++;
			}
			if (i < n && (src[i] === "e" || src[i] === "E")) {
				i++;
				if (i < n && (src[i] === "+" || src[i] === "-")) i++;
				while (i < n && src[i] >= "0" && src[i] <= "9") i++;
			}
			tokens.push({
				t: 15,
				v: +src.slice(start, i)
			});
			continue;
		}
		if (c === "$" && i + 1 < n && (src[i + 1] >= "a" && src[i + 1] <= "z" || src[i + 1] >= "A" && src[i + 1] <= "Z" || src[i + 1] === "_")) {
			const start = i;
			i++;
			while (i < n && (src[i] >= "a" && src[i] <= "z" || src[i] >= "A" && src[i] <= "Z" || src[i] >= "0" && src[i] <= "9" || src[i] === "_")) i++;
			tokens.push({
				t: 18,
				v: src.slice(start, i)
			});
			continue;
		}
		if (c >= "a" && c <= "z" || c >= "A" && c <= "Z" || c === "_") {
			const start = i;
			while (i < n && (src[i] >= "a" && src[i] <= "z" || src[i] >= "A" && src[i] <= "Z" || src[i] >= "0" && src[i] <= "9" || src[i] === "_")) i++;
			const word = src.slice(start, i);
			if (word === "true") {
				tokens.push({ t: 10 });
				continue;
			}
			if (word === "false") {
				tokens.push({ t: 11 });
				continue;
			}
			if (word === "null") {
				tokens.push({ t: 12 });
				continue;
			}
			const kind = c >= "A" && c <= "Z" ? 17 : 16;
			tokens.push({
				t: kind,
				v: word
			});
			continue;
		}
		if (c === "@" && i + 1 < n && (src[i + 1] >= "a" && src[i + 1] <= "z" || src[i + 1] >= "A" && src[i + 1] <= "Z" || src[i + 1] === "_")) {
			i++;
			const start = i;
			while (i < n && (src[i] >= "a" && src[i] <= "z" || src[i] >= "A" && src[i] <= "Z" || src[i] >= "0" && src[i] <= "9" || src[i] === "_")) i++;
			tokens.push({
				t: 35,
				v: src.slice(start, i)
			});
			continue;
		}
		i++;
	}
	tokens.push({ t: 13 });
	return tokens;
}
/** `typeof` results a scalar/enum leaf can be checked against. */
const SCALAR_TYPEOFS = [
	"string",
	"number",
	"boolean"
];
const NO_PROPS = {};
const NO_REQUIRED = [];
function jsType(value) {
	return Array.isArray(value) ? "array" : typeof value;
}
/** `{ $ref: "#/$defs/Name" }` → `"Name"`. */
function refName(s) {
	return typeof s["$ref"] === "string" ? s["$ref"].split("/").pop() : void 0;
}
/** Composite shapes can't be reliably matched to a single plain value. */
function isCompositeSchema(s) {
	return "$ref" in s || "anyOf" in s || "oneOf" in s || "allOf" in s;
}
/** Extract the scalar leaf type/enum from an already-narrowed JSON Schema object. */
function getScalarTypeInfo(s) {
	if (Array.isArray(s["enum"])) return { enumValues: s["enum"] };
	if ("const" in s) return { enumValues: [s["const"]] };
	switch (s["type"]) {
		case "string": return { expectedType: "string" };
		case "number":
		case "integer": return { expectedType: "number" };
		case "boolean": return { expectedType: "boolean" };
		default: return {};
	}
}
/** Read a JSON Schema fragment's `default`, if it carries one. */
function getSchemaDefaultValue(property) {
	if (!property || typeof property !== "object" || Array.isArray(property)) return;
	return property.default;
}
/** Returns the expected type for a param from its schema properties */
function getTypeFromSchema(property) {
	if (!property || typeof property !== "object" || Array.isArray(property)) return;
	const p = property;
	const ref = refName(p);
	if (ref) return ref;
	const leaf = getScalarTypeInfo(p);
	if (leaf.enumValues) return leaf.enumValues.map((v) => JSON.stringify(v)).join("|");
	if (leaf.expectedType) return leaf.expectedType;
	return typeof p.type === "string" ? p.type : void 0;
}
/**
* Build a typed signature like `Header(title*: string, variant: "a"|"b")` from
* compiled params — * marks required. Positional order is preserved so an LLM
* can fix swapped args.
*/
function buildParamsSignature(component, params) {
	return `${component}(${params.map((p) => {
		const type = getTypeFromSchema(p.schema);
		const marked = p.required ? `${p.name}*` : p.name;
		return type ? `${marked}: ${type}` : marked;
	}).join(", ")})`;
}
/** Checks a param's returned value against its expected value */
function checkTypeMismatch(value, info) {
	const actual = typeof value;
	if (info.enumValues) {
		if (!SCALAR_TYPEOFS.includes(actual)) return null;
		if (info.enumValues.includes(value)) return null;
		return {
			expected: `one of [${info.enumValues.map((v) => JSON.stringify(v)).join(", ")}]`,
			actual: JSON.stringify(value)
		};
	}
	if (info.expectedType && info.expectedType !== actual) return {
		expected: info.expectedType,
		actual: jsType(value)
	};
	return null;
}
function validationMessage(component, path, issue) {
	switch (issue.code) {
		case "type-mismatch": return `field "${path}" expects ${issue.expected} but got ${issue.actual}`;
		case "missing-required": return `missing required field "${path}"${issue.signature ? ` — signature: ${issue.signature}` : ""}`;
		case "null-required": return `required field "${path}" cannot be null${issue.signature ? ` — signature: ${issue.signature}` : ""}`;
		case "unknown-component": return `Unknown component "${component}" — not found in catalog or builtins${issue.available?.length ? `. Available components: ${issue.available.join(", ")}` : ""}`;
		case "inline-reserved": return `${component}() must be declared as a top-level statement, not used inline as a value`;
		case "excess-args": return `${component} takes ${issue.declared} arg(s), got ${issue.got} (${issue.got - issue.declared} excess dropped)`;
		case "unknown-function": return `Unknown function "@${component}": not a built-in or action step. The call evaluates to null`;
		case "no-root":
			if (issue.reason === "not-component") return "root does not evaluate to a component";
			if (issue.reason === "fallback") return `No root statement. Rendering the first statement that calls the root component ${component}`;
			return component ? `No root statement, and no statement calls the root component ${component}` : "No root statement";
	}
}
/** Append a validation error, deriving its message from the structured issue. */
function pushValidationIssue(ctx, component, path, issue) {
	ctx.errors.push({
		code: issue.code,
		component,
		path,
		message: validationMessage(component, path, issue),
		statementId: ctx.currentStatementId,
		...issue.code === "no-root" && issue.reason === "fallback" && { severity: "warning" }
	});
}
const INVALID = Symbol("invalid");
function resolveInvalidValue(required, defaultValue) {
	if (defaultValue !== void 0) return defaultValue;
	return required ? INVALID : void 0;
}
/**
* Position check for a component element in a data slot: slots that admit
* components ($ref / anyOf / oneOf members) are left unchecked, a slot
* declaring a plain-data shape can never be satisfied by a component, and
* unconstrained slots stay conservative.
*/
function validateElementPosition(element, s, component, path, ctx) {
	if (isCompositeSchema(s)) return false;
	if (typeof s["type"] === "string" || Array.isArray(s["enum"]) || "const" in s) {
		pushValidationIssue(ctx, component, path, {
			code: "type-mismatch",
			expected: typeof s["type"] === "string" ? s["type"] : "a literal value",
			actual: `component "${element.typeName}"`
		});
		return true;
	}
	return false;
}
/** The `$ref` names a slot allows: one for `$ref`, several for anyOf/oneOf. */
function slotRefNames(s) {
	return (s["anyOf"] ?? s["oneOf"] ?? [s]).map(refName);
}
/** True when every option of the slot is a `$ref` to a component. */
function isOnlyComponentSlot(s, ctx) {
	const names = slotRefNames(s);
	return names.length > 0 && names.every((n) => n !== void 0 && ctx.cat?.has(n));
}
/**
* Validate an object-shaped slot: container type, required keys (absent/null
* ones fill silently from their schema default), then each declared property
* recursively, resolving invalid children via the edge rule. Copies the object
* only when a key changes.
*/
function validateObjectValue(value, s, component, path, ctx) {
	if (typeof value !== "object" || Array.isArray(value)) {
		pushValidationIssue(ctx, component, path, {
			code: "type-mismatch",
			expected: "object",
			actual: jsType(value)
		});
		return INVALID;
	}
	const obj = value;
	let out;
	const props = s["properties"] && typeof s["properties"] === "object" ? s["properties"] : NO_PROPS;
	const required = Array.isArray(s["required"]) ? s["required"] : NO_REQUIRED;
	let invalid = false;
	if (!ctx.partial) for (const key of required) {
		const present = key in obj;
		if (!present || obj[key] == null) {
			const fallback = getSchemaDefaultValue(props[key]);
			if (fallback !== void 0) {
				(out ??= { ...obj })[key] = fallback;
				continue;
			}
			pushValidationIssue(ctx, component, `${path}/${key}`, { code: present ? "null-required" : "missing-required" });
			invalid = true;
		}
	}
	for (const key of Object.keys(props)) {
		if (!(key in obj)) continue;
		const sub = props[key];
		let next = validateSchemaValue(obj[key], sub, component, `${path}/${key}`, ctx);
		if (next === INVALID) {
			next = resolveInvalidValue(required.includes(key), getSchemaDefaultValue(sub));
			if (next === INVALID) {
				invalid = true;
				continue;
			}
		}
		if (next === obj[key]) continue;
		out ??= { ...obj };
		if (next === void 0) delete out[key];
		else out[key] = next;
	}
	return invalid ? INVALID : out ?? obj;
}
/**
* Validate an array slot. Invalid items are pruned; error paths keep the
* original indices. Copies the array only when an item changes.
*/
function validateArrayValue(value, s, component, path, ctx) {
	if (!Array.isArray(value)) {
		pushValidationIssue(ctx, component, path, {
			code: "type-mismatch",
			expected: "array",
			actual: jsType(value)
		});
		return INVALID;
	}
	const items = s["items"];
	if (!items || typeof items !== "object" || Array.isArray(items)) return value;
	let out;
	for (let i = 0; i < value.length; i++) {
		const next = validateSchemaValue(value[i], items, component, `${path}/${i}`, ctx);
		if (next !== value[i] && !out) out = value.slice(0, i);
		if (out && next !== INVALID) out.push(next);
	}
	return out ?? value;
}
/**
* Validate a scalar/enum leaf. Enum membership defers while streaming — a
* partial literal may still complete toward a valid member; scalar type
* checks stay on (a wrong type won't become right with more input).
*/
function validateLeafValue(value, s, component, path, ctx) {
	const leaf = getScalarTypeInfo(s);
	if (leaf.expectedType == null && leaf.enumValues == null) return false;
	if (leaf.enumValues && ctx.partial) return false;
	const mismatch = checkTypeMismatch(value, leaf);
	if (mismatch) {
		pushValidationIssue(ctx, component, path, {
			code: "type-mismatch",
			...mismatch
		});
		return true;
	}
	return false;
}
/**
* Recursively validate a materialized value against a JSON Schema fragment.
* Dispatches on the schema shape: objects and arrays descend recursively
* (reporting nested errors with JSON-pointer paths), leaf scalars check
* type/enum, and component elements get a position check only (their own args
* validate separately).
*
* Every violation is reported, then the same rule (resolveInvalidValue)
* applies at each recursion edge: schema default → substitute; REQUIRED edge →
* parent invalid, caller repeats one level up; OPTIONAL edge → prune. ARRAY
* ITEMS are always pruned. Absent/null required keys fill silently from their
* schema default; reported violations keep their error even when a default steps in.
*
* Never mutates: returns the value itself when nothing changes, a cleaned copy
* when something does, or INVALID.
*/
function validateSchemaValue(value, schema, component, path, ctx) {
	if (!schema || typeof schema !== "object" || Array.isArray(schema)) return value;
	const s = schema;
	if (value == null) return value;
	if (isASTNode(value)) return value;
	if (isElementNode(value)) return validateElementPosition(value, s, component, path, ctx) ? INVALID : value;
	if (isCompositeSchema(s)) {
		if (!isOnlyComponentSlot(s, ctx)) return value;
		pushValidationIssue(ctx, component, path, {
			code: "type-mismatch",
			expected: slotRefNames(s).join(" | "),
			actual: Array.isArray(value) ? "array" : typeof value === "object" ? "plain object" : typeof value
		});
		return INVALID;
	}
	const type = s["type"];
	if (type === "object") return validateObjectValue(value, s, component, path, ctx);
	if (type === "array") return validateArrayValue(value, s, component, path, ctx);
	return validateLeafValue(value, s, component, path, ctx) ? INVALID : value;
}
/**
* Recursively check if a prop value contains any AST nodes that need runtime
* evaluation. Walks into arrays, ElementNode children, and plain objects.
*/
function containsDynamicValue(v) {
	if (v == null || typeof v !== "object") return false;
	if (isASTNode(v)) return true;
	if (Array.isArray(v)) return v.some(containsDynamicValue);
	if (isElementNode(v)) return Object.values(v.props).some(containsDynamicValue);
	const obj = v;
	if (Array.isArray(obj.steps)) return true;
	return Object.values(obj).some(containsDynamicValue);
}
/**
* Resolve a Ref node: inline from symbol table, detect cycles, emit RuntimeRef
* for Query/Mutation declarations. Shared by materializeValue and materializeExpr.
*/
function resolveRef(name, ctx, mode) {
	if (ctx.visited.has(name)) {
		ctx.unres.push(name);
		return mode === "expr" ? {
			k: "Ph",
			n: name
		} : null;
	}
	if (!ctx.syms.has(name)) {
		ctx.unres.push(name);
		return mode === "expr" ? {
			k: "Ph",
			n: name
		} : null;
	}
	const target = ctx.syms.get(name);
	ctx.unreached?.delete(name);
	if (target.k === "Comp" && isReservedCall(target.name)) return {
		k: "RuntimeRef",
		n: name,
		refType: target.name === RESERVED_CALLS.Mutation ? "mutation" : "query"
	};
	ctx.visited.add(name);
	const prevStatementId = ctx.currentStatementId;
	ctx.currentStatementId = name;
	try {
		const result = mode === "value" ? materializeValue(target, ctx) : materializeExpr(target, ctx);
		if (mode === "value" && isElementNode(result)) result.statementId = name;
		return result;
	} finally {
		ctx.currentStatementId = prevStatementId;
		ctx.visited.delete(name);
	}
}
/** Registry calls (functions and steps) and reserved calls stay AST for the runtime. */
function isRuntimeCall(name, ctx) {
	return getCallDefs(ctx.cat).has(name) || isReservedCall(name);
}
function nameArgs(args, params) {
	const named = {};
	for (let i = 0; i < params.length && i < args.length; i++) named[params[i].name] = args[i];
	return named;
}
function mapCallArgs(name, args, def, ctx) {
	const { params } = def;
	if (args.length > params.length) pushValidationIssue(ctx, name, "", {
		code: "excess-args",
		declared: params.length,
		got: args.length
	});
	const mapped = nameArgs(args, params);
	let invalid = false;
	const errorsBefore = ctx.errors.length;
	for (const p of params) {
		const arg = mapped[p.name];
		const lit = arg ? literalValue(arg) : { v: void 0 };
		if (!lit) continue;
		if (lit.v == null) {
			if (!p.required || p.defaultValue !== void 0) continue;
			pushValidationIssue(ctx, name, `/${p.name}`, {
				code: arg ? "null-required" : "missing-required",
				signature: buildParamsSignature(name, params)
			});
			invalid = true;
			continue;
		}
		let next = validateSchemaValue(lit.v, p.schema, name, `/${p.name}`, ctx);
		if (next === INVALID) next = resolveInvalidValue(p.required, p.defaultValue);
		if (next === INVALID) invalid = true;
		else if (next === void 0) delete mapped[p.name];
		else if (next !== lit.v) mapped[p.name] = toLiteralAST(next);
	}
	if (def.kind === "action" && ctx.errors.length > errorsBefore) invalid = true;
	return invalid ? null : mapped;
}
function materializeCall(node, ctx, materializeArg) {
	const args = node.args.map(materializeArg);
	const def = getCallDefs(ctx.cat).get(node.name);
	if (!def || def.lazy) return {
		...node,
		args
	};
	const mappedProps = def.builtin ? nameArgs(args, def.params) : mapCallArgs(node.name, args, def, ctx);
	if (mappedProps) return {
		...node,
		args,
		mappedProps
	};
	return def.kind === "action" ? {
		k: "Comp",
		name: "Action",
		args: [{
			k: "Arr",
			els: []
		}]
	} : { k: "Null" };
}
function nameRawCallArgs(args, ctx, statementId) {
	const prevStatementId = ctx.currentStatementId;
	ctx.currentStatementId = statementId;
	const seen = /* @__PURE__ */ new Set();
	for (const arg of args) walkAST(arg, (node) => {
		if (node.k !== "Comp" || seen.has(node)) return;
		seen.add(node);
		const def = getCallDefs(ctx.cat).get(node.name);
		if (!def || def.lazy) return;
		node.mappedProps = (def.builtin ? null : mapCallArgs(node.name, node.args, def, ctx)) ?? nameArgs(node.args, def.params);
	});
	ctx.currentStatementId = prevStatementId;
}
/**
* If node is a lazy builtin like Each(arr, varName, template), temporarily
* scope the iterator variable during materialization so template refs resolve.
* Returns the materialized Comp node, or null if not a lazy builtin.
*/
function materializeLazyBuiltin(node, ctx, scopedRefs) {
	const def = getCallDefs(ctx.cat).get(node.name);
	if (def?.kind !== "function" || !def.lazy || node.args.length < 3) return null;
	const varArg = node.args[1];
	const varName = varArg.k === "Ref" ? varArg.n : varArg.k === "Str" ? varArg.v : null;
	if (!varName) return null;
	const nextScopedRefs = new Set(scopedRefs);
	nextScopedRefs.add(varName);
	const recursedArgs = node.args.map((a, i) => i === 1 ? a : materializeExprInternal(a, ctx, nextScopedRefs));
	return {
		...node,
		args: recursedArgs
	};
}
function materializeExprInternal(node, ctx, scopedRefs) {
	switch (node.k) {
		case "Ref": return scopedRefs.has(node.n) ? node : resolveRef(node.n, ctx, "expr");
		case "Ph": return node;
		case "Comp": {
			if (node.fn && !isRuntimeCall(node.name, ctx)) {
				pushValidationIssue(ctx, node.name, "", { code: "unknown-function" });
				return { k: "Null" };
			}
			const lazy = materializeLazyBuiltin(node, ctx, scopedRefs);
			if (lazy) return lazy;
			if (isRuntimeCall(node.name, ctx)) return materializeCall(node, ctx, (a) => materializeExprInternal(a, ctx, scopedRefs));
			const recursedArgs = node.args.map((a) => materializeExprInternal(a, ctx, scopedRefs));
			const def = ctx.cat?.get(node.name);
			if (def) {
				const mappedProps = {};
				for (let i = 0; i < def.params.length && i < recursedArgs.length; i++) mappedProps[def.params[i].name] = recursedArgs[i];
				return {
					...node,
					args: recursedArgs,
					mappedProps
				};
			}
			pushValidationIssue(ctx, node.name, "", {
				code: "unknown-component",
				available: ctx.cat && [...ctx.cat.keys()]
			});
			return {
				...node,
				args: recursedArgs
			};
		}
		case "Arr": return {
			...node,
			els: node.els.map((e) => materializeExprInternal(e, ctx, scopedRefs))
		};
		case "Obj": return {
			...node,
			entries: node.entries.map(([k, v]) => [k, materializeExprInternal(v, ctx, scopedRefs)])
		};
		case "BinOp": return {
			...node,
			left: materializeExprInternal(node.left, ctx, scopedRefs),
			right: materializeExprInternal(node.right, ctx, scopedRefs)
		};
		case "UnaryOp": return {
			...node,
			operand: materializeExprInternal(node.operand, ctx, scopedRefs)
		};
		case "Ternary": return {
			...node,
			cond: materializeExprInternal(node.cond, ctx, scopedRefs),
			then: materializeExprInternal(node.then, ctx, scopedRefs),
			else: materializeExprInternal(node.else, ctx, scopedRefs)
		};
		case "Member": return {
			...node,
			obj: materializeExprInternal(node.obj, ctx, scopedRefs)
		};
		case "Index": return {
			...node,
			obj: materializeExprInternal(node.obj, ctx, scopedRefs),
			index: materializeExprInternal(node.index, ctx, scopedRefs)
		};
		case "Assign": return {
			...node,
			value: materializeExprInternal(node.value, ctx, scopedRefs)
		};
		default: return node;
	}
}
/**
* Normalize an AST node for use inside runtime expressions.
* Resolves Refs, adds mappedProps to catalog Comp nodes.
* Returns ASTNode — structure preserved for runtime evaluation by the evaluator.
*/
function materializeExpr(node, ctx) {
	return materializeExprInternal(node, ctx, /* @__PURE__ */ new Set());
}
/**
* Schema-aware materialization: resolves refs, normalizes catalog component args
* to named props, validates required props, applies defaults, converts literals
* to plain values, and preserves runtime expressions as AST nodes — all in a
* single recursive traversal.
*
* Returns:
*   - ElementNode for catalog/unknown components
*   - ASTNode for builtins and runtime expression nodes
*   - Plain values for literals, arrays, objects
*   - null for placeholders
*/
function materializeValue(node, ctx) {
	switch (node.k) {
		case "Ref": return resolveRef(node.n, ctx, "value");
		case "Str": return node.v;
		case "Num": return node.v;
		case "Bool": return node.v;
		case "Null": return null;
		case "Ph": return null;
		case "Arr": {
			const items = [];
			for (const e of node.els) {
				if (e.k === "Ph") continue;
				const value = materializeValue(e, ctx);
				if (value === null && (e.k === "Comp" || e.k === "Ref")) continue;
				items.push(value);
			}
			return items;
		}
		case "Obj": {
			const o = {};
			for (const [k, v] of node.entries) o[k] = materializeValue(v, ctx);
			return o;
		}
		case "Comp": {
			const { name, args } = node;
			if (node.fn && !isRuntimeCall(name, ctx)) {
				pushValidationIssue(ctx, name, "", { code: "unknown-function" });
				return null;
			}
			if (isReservedCall(name)) {
				pushValidationIssue(ctx, name, "", { code: "inline-reserved" });
				return null;
			}
			if (isRuntimeCall(name, ctx)) {
				const lazy = materializeLazyBuiltin(node, ctx, /* @__PURE__ */ new Set());
				if (lazy) return lazy;
				return materializeCall(node, ctx, (a) => materializeExpr(a, ctx));
			}
			const def = ctx.cat?.get(name);
			const props = {};
			if (def) {
				let dropComponent = false;
				for (let i = 0; i < def.params.length && i < args.length; i++) {
					const param = def.params[i];
					const value = materializeValue(args[i], ctx);
					props[param.name] = value;
					if (param.schema === void 0) continue;
					let next = validateSchemaValue(value, param.schema, name, `/${param.name}`, ctx);
					if (next === INVALID) {
						next = resolveInvalidValue(param.required, param.defaultValue);
						if (next === INVALID) dropComponent = true;
						else if (next === void 0) delete props[param.name];
					}
					if (next !== INVALID && next !== void 0) props[param.name] = next;
				}
				if (args.length > def.params.length) pushValidationIssue(ctx, name, "", {
					code: "excess-args",
					declared: def.params.length,
					got: args.length
				});
				const missingRequired = def.params.filter((p) => p.required && (!(p.name in props) || props[p.name] === null));
				if (missingRequired.length) {
					const stillInvalid = missingRequired.filter((p) => {
						if (p.defaultValue !== void 0) {
							props[p.name] = p.defaultValue;
							return false;
						}
						return true;
					});
					if (stillInvalid.length) {
						for (const p of stillInvalid) pushValidationIssue(ctx, name, `/${p.name}`, {
							code: p.name in props ? "null-required" : "missing-required",
							signature: buildParamsSignature(name, def.params)
						});
						return null;
					}
				}
				if (dropComponent) return null;
			} else {
				pushValidationIssue(ctx, name, "", {
					code: "unknown-component",
					available: ctx.cat && [...ctx.cat.keys()]
				});
				return null;
			}
			const hasDynamicProps = Object.values(props).some((v) => containsDynamicValue(v));
			return {
				type: "element",
				typeName: name,
				props,
				partial: ctx.partial,
				hasDynamicProps
			};
		}
		default:
			if (isRuntimeExpr(node)) return materializeExpr(node, ctx);
			return node;
	}
}
/**
* Auto-close unclosed strings and brackets so that partial/streaming input
* can be parsed without syntax errors.
*/
function autoClose(input) {
	const stack = [];
	let inStr = false;
	let esc = false;
	for (let i = 0; i < input.length; i++) {
		const c = input[i];
		if (esc) {
			esc = false;
			continue;
		}
		if (c === "\\" && inStr) {
			esc = true;
			continue;
		}
		if (inStr) {
			if (c === inStr) inStr = false;
			continue;
		}
		if (c === "\"" || c === "'") {
			inStr = c;
			continue;
		}
		if (c === "(" || c === "[" || c === "{") stack.push(c);
		else if (c === ")" && stack[stack.length - 1] === "(") stack.pop();
		else if (c === "]" && stack[stack.length - 1] === "[") stack.pop();
		else if (c === "}" && stack[stack.length - 1] === "{") stack.pop();
	}
	if (!(!!inStr || stack.length > 0)) return {
		text: input,
		wasIncomplete: false
	};
	let out = input;
	if (inStr) {
		if (esc) out += "\\";
		out += inStr;
	}
	for (let j = stack.length - 1; j >= 0; j--) out += stack[j] === "(" ? ")" : stack[j] === "[" ? "]" : "}";
	return {
		text: out,
		wasIncomplete: true
	};
}
/**
* Splits the flat token stream into individual statements.
*
* Each statement has the form `identifier = expression`. Statements are
* separated by newlines at depth 0 (newlines inside brackets are ignored).
*
* Accepts `Ident`, `Type`, and `StateVar` as statement identifiers.
* For StateVar, the id is the full token value including $ (e.g., "$count").
*
* Invalid lines (no `=`, or no identifier) are silently skipped.
*/
function split(tokens) {
	const stmts = [];
	let pos = 0;
	while (pos < tokens.length) {
		while (pos < tokens.length && tokens[pos].t === 0) pos++;
		if (pos >= tokens.length || tokens[pos].t === 13) break;
		const tok = tokens[pos];
		if (tok.t !== 16 && tok.t !== 17 && tok.t !== 18) {
			while (pos < tokens.length && tokens[pos].t !== 0 && tokens[pos].t !== 13) pos++;
			continue;
		}
		const id = tok.v;
		const idTokenType = tok.t;
		pos++;
		if (pos >= tokens.length || tokens[pos].t !== 9) {
			while (pos < tokens.length && tokens[pos].t !== 0 && tokens[pos].t !== 13) pos++;
			continue;
		}
		pos++;
		const expr = [];
		let depth = 0;
		let ternaryDepth = 0;
		while (pos < tokens.length && tokens[pos].t !== 13) {
			const tt = tokens[pos].t;
			if (tt === 0 && depth <= 0 && ternaryDepth <= 0) {
				let peek = pos + 1;
				while (peek < tokens.length && tokens[peek].t === 0) peek++;
				const nextT = peek < tokens.length ? tokens[peek].t : 13;
				if (nextT === 34 || nextT === 8 && ternaryDepth > 0) {
					pos++;
					continue;
				}
				break;
			}
			if (tt === 0) {
				pos++;
				continue;
			}
			if (tt === 1 || tt === 3 || tt === 5) depth++;
			else if ((tt === 2 || tt === 4 || tt === 6) && depth > 0) depth--;
			else if (tt === 34 && depth === 0) ternaryDepth++;
			else if (tt === 8 && depth === 0 && ternaryDepth > 0) ternaryDepth--;
			expr.push(tokens[pos++]);
		}
		if (expr.length) stmts.push({
			id,
			idTokenType,
			tokens: expr
		});
	}
	return stmts;
}
function emptyResult(incomplete = true) {
	return {
		root: null,
		meta: {
			incomplete,
			unresolved: [],
			orphaned: [],
			statementCount: 0,
			errors: []
		},
		stateDeclarations: {},
		queryStatements: [],
		mutationStatements: []
	};
}
/**
* Walk an AST node to collect all StateRef ($variable) names referenced
* within. Used at parse time to pre-compute per-query state dependencies.
*/
function collectQueryDeps(node) {
	if (!isASTNode(node)) return [];
	const refs = /* @__PURE__ */ new Set();
	walkAST(node, (current) => {
		if (current.k === "StateRef") refs.add(current.n);
	});
	return [...refs];
}
/**
* Classify a raw statement + parsed expression into a typed Statement.
* Determined at parse time from token type + expression shape.
*/
function classifyStatement(raw, expr) {
	if (expr.k === "Comp" && expr.name === RESERVED_CALLS.Query) {
		const deps = collectQueryDeps(expr.args[1]);
		return {
			kind: "query",
			id: raw.id,
			call: {
				callee: RESERVED_CALLS.Query,
				args: expr.args
			},
			expr,
			deps: deps.length > 0 ? deps : void 0
		};
	}
	if (expr.k === "Comp" && expr.name === RESERVED_CALLS.Mutation) return {
		kind: "mutation",
		id: raw.id,
		call: {
			callee: RESERVED_CALLS.Mutation,
			args: expr.args
		},
		expr
	};
	if (raw.idTokenType === 18) return {
		kind: "state",
		id: raw.id,
		init: expr
	};
	return {
		kind: "value",
		id: raw.id,
		expr
	};
}
function extractStatements(stmts, ctx, partialRef) {
	const stateDeclarations = {};
	const queryStatements = [];
	const mutationStatements = [];
	for (const stmt of stmts) switch (stmt.kind) {
		case "state":
			stateDeclarations[stmt.id] = materializeValue(stmt.init, ctx);
			break;
		case "query":
			nameRawCallArgs(stmt.call.args, ctx, stmt.id);
			queryStatements.push({
				statementId: stmt.id,
				toolAST: stmt.call.args[0] ?? null,
				argsAST: stmt.call.args[1] ?? null,
				defaultsAST: stmt.call.args[2] ?? null,
				refreshAST: stmt.call.args[3] ?? null,
				deps: stmt.deps,
				complete: true
			});
			break;
		case "mutation":
			nameRawCallArgs(stmt.call.args, ctx, stmt.id);
			mutationStatements.push({
				statementId: stmt.id,
				toolAST: stmt.call.args[0] ?? null,
				argsAST: stmt.call.args[1] ?? null
			});
	}
	for (const stmt of stmts) {
		const nodes = stmt.kind === "state" ? [stmt.init] : stmt.kind === "value" ? [stmt.expr] : stmt.kind === "query" || stmt.kind === "mutation" ? stmt.call.args : [];
		for (const node of nodes) for (const dep of collectQueryDeps(node)) {
			if (dep === partialRef?.name && partialRef.stmts.has(stmt)) continue;
			if (!(dep in stateDeclarations)) stateDeclarations[dep] = null;
		}
	}
	return {
		stateDeclarations,
		queryStatements,
		mutationStatements
	};
}
const DEFAULT_ROOT_STATEMENT_ID = "root";
/** A call to a library component: not an `@` function, built-in, Query or Mutation. */
function isComponentCall(node) {
	return node?.k === "Comp" && !node.fn && !isBuiltin(node.name) && !isReservedCall(node.name);
}
/** Entry: `root`, else the first statement that calls the root component. */
function pickEntry(stmtMap, rootName) {
	if (stmtMap.has(DEFAULT_ROOT_STATEMENT_ID)) return {
		id: DEFAULT_ROOT_STATEMENT_ID,
		fallback: false
	};
	for (const stmt of stmtMap.values()) if (stmt.kind === "value" && isComponentCall(stmt.expr) && stmt.expr.name === rootName) return {
		id: stmt.id,
		fallback: true
	};
	return null;
}
/** Follow refs to the entry's value; a component call that did not render was dropped by validation. */
function resolvesToComponentCall(node, syms) {
	const seen = /* @__PURE__ */ new Set();
	while (node?.k === "Ref" && !seen.has(node.n)) {
		seen.add(node.n);
		node = syms.get(node.n);
	}
	return isComponentCall(node);
}
/** True when a runtime expression can produce a component, e.g. `$t ? A : B`. */
function containsComponent(node) {
	let found = false;
	walkAST(node, (current) => {
		if (isComponentCall(current)) found = true;
	});
	return found;
}
function buildResult(stmtMap, typedStmts, wasIncomplete, stmtCount, cat, rootName, partialRef) {
	const entry = pickEntry(stmtMap, rootName);
	const syms = /* @__PURE__ */ new Map();
	for (const [id, stmt] of stmtMap) syms.set(id, stmt.kind === "state" ? stmt.init : stmt.expr);
	const unres = [];
	const errors = [];
	const unreached = /* @__PURE__ */ new Set();
	for (const [id, stmt] of stmtMap) {
		if (id === entry?.id) continue;
		if (stmt.kind === "state" || stmt.kind === "query" || stmt.kind === "mutation") continue;
		unreached.add(id);
	}
	const ctx = {
		syms,
		cat,
		errors,
		unres,
		visited: /* @__PURE__ */ new Set(),
		partial: wasIncomplete,
		currentStatementId: entry?.id,
		unreached
	};
	let root = null;
	let rootExpression;
	if (entry) {
		const materialized = materializeValue(syms.get(entry.id), ctx);
		if (isElementNode(materialized)) {
			root = materialized;
			root.statementId = entry.id;
		} else if (isASTNode(materialized) && containsComponent(materialized)) rootExpression = materialized;
	}
	const { stateDeclarations, queryStatements, mutationStatements } = extractStatements(typedStmts, ctx, partialRef);
	ctx.currentStatementId = entry?.id;
	const component = rootName ?? "";
	if (!entry) pushValidationIssue(ctx, component, "", {
		code: "no-root",
		reason: "missing"
	});
	else if (!root && !rootExpression && !resolvesToComponentCall(syms.get(entry.id), syms)) pushValidationIssue(ctx, component, "", {
		code: "no-root",
		reason: "not-component"
	});
	else if (entry.fallback) pushValidationIssue(ctx, component, "", {
		code: "no-root",
		reason: root ? "fallback" : "missing"
	});
	const orphaned = entry ? [...unreached] : [];
	return {
		root,
		...rootExpression ? { rootExpression } : {},
		meta: {
			incomplete: wasIncomplete,
			unresolved: unres,
			orphaned,
			statementCount: stmtCount,
			errors
		},
		stateDeclarations,
		queryStatements,
		mutationStatements
	};
}
function skipString(input, start) {
	if (input[start] !== "\"") return start;
	let i = start + 1;
	while (i < input.length) {
		const c = input[i];
		if (c === "\\") i += 2;
		else if (c === "\"") return i + 1;
		else i++;
	}
	return i;
}
/** Extract code from markdown fences, or return as-is if no fences found.
*  String-context-aware: skips ``` inside double-quoted strings. */
function stripFences(input) {
	const blocks = [];
	let i = 0;
	while (i < input.length) {
		let fenceStart = -1;
		while (i < input.length) {
			const nextI = skipString(input, i);
			if (nextI > i) {
				i = nextI;
				continue;
			}
			if (input[i] === "`" && i + 1 < input.length && input[i + 1] === "`" && i + 2 < input.length && input[i + 2] === "`") {
				fenceStart = i;
				break;
			}
			i++;
		}
		if (fenceStart === -1) break;
		let j = fenceStart + 3;
		while (j < input.length && input[j] !== "\n") j++;
		if (j >= input.length) {
			blocks.push(input.slice(fenceStart + 3).replace(/^[^\n]*\n?/, ""));
			i = input.length;
			break;
		}
		j++;
		let closePos = -1;
		let k = j;
		while (k < input.length) {
			const nextK = skipString(input, k);
			if (nextK > k) {
				k = nextK;
				continue;
			}
			if (input[k] === "`" && k + 1 < input.length && input[k + 1] === "`" && k + 2 < input.length && input[k + 2] === "`") {
				closePos = k;
				break;
			}
			k++;
		}
		if (closePos !== -1) {
			blocks.push(input.slice(j, closePos));
			i = closePos + 3;
		} else {
			blocks.push(input.slice(j));
			i = input.length;
		}
	}
	if (blocks.length > 0) return blocks.join("\n");
	if (input.startsWith("```")) {
		let j = 3;
		while (j < input.length && input[j] !== "\n") j++;
		const start = j < input.length ? j + 1 : 3;
		const body = input.slice(start);
		const trailingFence = body.lastIndexOf("```");
		if (trailingFence !== -1) return body.slice(0, trailingFence);
		return body;
	}
	return input;
}
/** Strip // and # line comments outside of strings (handles both " and ' delimiters). */
function stripComments(input) {
	let inStr = false;
	return input.split("\n").map((line) => {
		for (let i = 0; i < line.length; i++) {
			const c = line[i];
			if (inStr) {
				if (c === "\\" && i + 1 < line.length) {
					i++;
					continue;
				}
				if (c === inStr) inStr = false;
				continue;
			}
			if (c === "\"" || c === "'") {
				inStr = c;
				continue;
			}
			if (c === "/" && line[i + 1] === "/") return line.substring(0, i).trimEnd();
			if (c === "#") return line.substring(0, i).trimEnd();
		}
		return line;
	}).join("\n");
}
/** Clean LLM response: strip fences, comments, whitespace. */
function preprocess(input) {
	return stripComments(stripFences(input.trim())).trim();
}
/**
* Parse a complete openui-lang string in one pass.
*
* @param input  - Full openui-lang source text (may be partial/streaming)
* @param cat    - Param map for positional-arg → named-prop mapping
* @returns      ParseResult with root ElementNode (or null) and metadata
*/
function parse(input, cat, rootName) {
	const trimmed = preprocess(input);
	if (!trimmed) return emptyResult();
	const { text, wasIncomplete } = autoClose(trimmed);
	const stmts = split(tokenize(text));
	if (!stmts.length) return emptyResult(wasIncomplete);
	const stmtMap = /* @__PURE__ */ new Map();
	for (const s of stmts) {
		const stmt = classifyStatement(s, parseExpression(s.tokens));
		stmtMap.set(s.id, stmt);
	}
	return buildResult(stmtMap, [...stmtMap.values()], wasIncomplete, stmtMap.size, cat, rootName);
}
function inlineActionRefs(node, defs) {
	if (!node || typeof node !== "object") return node;
	const ref = node.$ref;
	if (typeof ref === "string") return defs.has(ref) ? inlineActionRefs(defs.get(ref), defs) : node;
	const copy = Array.isArray(node) ? [...node] : { ...node };
	let changed = false;
	for (const [key, value] of Object.entries(copy)) {
		copy[key] = inlineActionRefs(value, defs);
		changed ||= copy[key] !== value;
	}
	return changed ? copy : node;
}
function compileParams(def, defs) {
	const properties = def.properties ?? {};
	const required = def.required ?? [];
	return Object.keys(properties).map((key) => ({
		name: key,
		required: required.includes(key),
		defaultValue: getSchemaDefaultValue(properties[key]),
		schema: defs.size ? inlineActionRefs(properties[key], defs) : properties[key]
	}));
}
function compileSchema(schema) {
	const map = /* @__PURE__ */ new Map();
	const components = schema.properties && new Set(Object.keys(schema.properties));
	const defs = /* @__PURE__ */ new Map();
	for (const name of [...Object.keys(ACTION_DEFS), ...Object.keys(schema.actions ?? {})]) {
		const body = schema.$defs?.[name];
		if (body && !components?.has(name)) defs.set(`#/$defs/${name}`, body);
	}
	for (const [name, def] of Object.entries(schema.$defs ?? {})) {
		if (components ? !components.has(name) : defs.has(`#/$defs/${name}`)) continue;
		map.set(name, { params: compileParams(def, defs) });
	}
	map.callDefs = new Map(BUILTIN_CALLS);
	for (const [name, fn] of Object.entries(schema.functions ?? {})) map.callDefs.set(name, {
		kind: "function",
		params: compileParams(fn.params, defs)
	});
	for (const [name, action] of Object.entries(schema.actions ?? {})) map.callDefs.set(name, {
		kind: "action",
		params: compileParams(action.params, defs)
	});
	return map;
}
/**
* Create a parser from a library JSON Schema document.
* Pass `library.toJSONSchema()` to get the schema.
*
* @example
* ```ts
* const parser = createParser(library.toJSONSchema());
* const result = parser.parse(openuiLangString);
* ```
*/
function createParser(schema, rootName) {
	const paramMap = compileSchema(schema);
	return { parse(input) {
		const telemetry = prepareParserParseTelemetry();
		try {
			const result = parse(input, paramMap, rootName);
			captureParserParseResult(telemetry, result);
			return result;
		} catch (error) {
			captureParserParseException(telemetry);
			throw error;
		}
	} };
}
//#endregion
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
const to = number$1().int().nonnegative().optional();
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
		goal: number$1().positive().optional(),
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
		values: array$1(number$1()).min(2).optional()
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
		value: number$1().min(0).max(1)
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
		options: array$1(string()).min(2),
		selected: number$1().int().nonnegative()
	}),
	object({
		type: literal$1("chat"),
		id,
		messages: array$1(object({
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
		lanes: array$1(object({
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
		values: array$1(number$1().min(0)).min(1),
		labels: array$1(string()).optional(),
		highlight: number$1().int().nonnegative().optional(),
		goal: number$1().positive().optional(),
		max: number$1().positive().optional(),
		unit: string().optional(),
		scores: array$1(number$1().min(0).max(1)).optional()
	}),
	object({
		type: literal$1("note"),
		id,
		title: string(),
		lines: array$1(object({
			text: string(),
			changed: boolean().optional()
		})).min(1)
	}),
	object({
		type: literal$1("table"),
		id,
		columns: array$1(string()).min(1),
		rows: array$1(array$1(string())),
		caption: string().optional(),
		kinds: array$1(ColumnKind).optional(),
		highlight: number$1().int().nonnegative().optional(),
		cards: boolean().optional(),
		fold: number$1().int().positive().optional()
	}),
	object({
		type: literal$1("line"),
		id,
		label: string().optional(),
		values: array$1(number$1()).min(2),
		labels: array$1(string()).optional(),
		unit: string().optional()
	}),
	object({
		type: literal$1("tabs"),
		id,
		options: array$1(object({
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
		items: array$1(object({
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
		items: array$1(object({
			text: string(),
			done: boolean().optional()
		})).min(1),
		ticked: array$1(string()).optional()
	}),
	object({
		type: literal$1("compare"),
		id,
		columns: array$1(string()).min(2).max(3),
		rows: array$1(object({
			label: string(),
			values: array$1(string()),
			best: number$1().int().nonnegative().optional(),
			better: Better.optional()
		})).min(1),
		verdict: array$1(string()).min(1).max(3).optional(),
		fold: number$1().int().positive().optional()
	}),
	object({
		type: literal$1("form"),
		id,
		fields: array$1(discriminatedUnion("kind", [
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
				value: number$1(),
				min: number$1(),
				max: number$1(),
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
		options: array$1(object({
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
		tags: array$1(string()).optional(),
		facts: array$1(object({
			icon: Icon,
			text: string()
		})).optional(),
		actions: array$1(object({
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
		hops: array$1(object({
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
		rows: array$1(object({
			label: string(),
			max: number$1().positive(),
			items: array$1(object({
				name: string(),
				value: number$1().min(0),
				text: string(),
				score: number$1().min(0).max(1).optional()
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
		score: number$1().min(0).max(1).optional(),
		values: array$1(number$1().min(0)).min(2),
		labels: array$1(string()).optional(),
		scores: array$1(number$1().min(0).max(1)).optional(),
		max: number$1().positive().optional(),
		goal: number$1().positive().optional(),
		highlight: number$1().int().nonnegative().optional(),
		low: number$1().int().nonnegative().optional(),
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
		items: array$1(object({
			title: string(),
			text: string(),
			agent: string(),
			icon: Icon,
			time: string(),
			unread: number$1().int().positive().optional(),
			working: boolean().optional(),
			to
		})).min(1)
	}),
	object({
		type: literal$1("ring"),
		id,
		value: number$1().min(0).max(1),
		label: string(),
		sub: string().optional(),
		score: number$1().min(0).max(1).optional()
	}),
	object({
		type: literal$1("scale"),
		id,
		labels: array$1(string()).min(2).max(5)
	}),
	object({
		type: literal$1("days"),
		id,
		items: array$1(object({
			label: string(),
			day: string(),
			free: number$1().int().nonnegative(),
			to
		})).min(2),
		selected: number$1().int().nonnegative().optional(),
		max: number$1().int().positive().optional()
	}),
	object({
		type: literal$1("slots"),
		id,
		items: array$1(object({
			label: string(),
			taken: boolean().optional(),
			to
		})).min(2),
		selected: number$1().int().nonnegative().optional()
	}),
	object({
		type: literal$1("map"),
		id,
		image: string().min(1),
		pins: array$1(object({
			x: number$1().min(0).max(100),
			y: number$1().min(0).max(100),
			label: string(),
			to
		})).min(1),
		selected: number$1().int().nonnegative().optional(),
		title: string().optional(),
		sub: string().optional()
	}),
	object({
		type: literal$1("calendar"),
		id,
		values: array$1(number$1().min(0).max(1)).min(28).max(31),
		first: number$1().int().min(0).max(6),
		label: string().optional(),
		weekdays: array$1(string()).length(7).optional(),
		today: number$1().int().nonnegative().optional(),
		scores: array$1(number$1().min(0).max(1)).optional(),
		off: array$1(number$1().int().nonnegative()).optional()
	}),
	object({
		type: literal$1("tags"),
		id,
		options: array$1(string()).min(1),
		picked: array$1(string()).optional()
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
		height: number$1().min(40).max(2e3).optional(),
		layout: _enum([
			"box",
			"full",
			"background"
		]).optional(),
		tools: array$1(ToolName).max(16).optional()
	}),
	object({
		type: literal$1("card"),
		id,
		title: string().optional(),
		app: App.optional(),
		children: array$1(Piece)
	}),
	object({
		type: literal$1("group"),
		id,
		layout: _enum(["column", "row"]).optional(),
		children: array$1(Piece)
	}),
	object({
		type: literal$1("detail"),
		id,
		children: array$1(Piece),
		selected: to
	})
]));
const Page = object({
	type: literal$1("page"),
	title: string().optional(),
	blocks: array$1(Piece)
});
//#endregion
//#region ../contract/src/scenario.ts
const Step = object({
	time: string().regex(/^\d{2}:\d{2}$/),
	caption: string().min(1),
	why: string().optional(),
	trace: array$1(string()).optional(),
	aurora: boolean().optional(),
	badges: partialRecord(App, number$1().int().positive()).optional(),
	page: Page,
	sheet: object({
		close: number$1().int().nonnegative(),
		blocks: Page.shape.blocks.min(1)
	}).optional()
});
object({
	id: string().min(1),
	title: string().min(1),
	icon: Icon,
	summary: string().min(1),
	tour: array$1(number$1().int().nonnegative()).min(1),
	steps: array$1(Step).min(1)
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
		const out = array$1(strip(d.element));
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
	const out = array$1(object({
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
		children: array$1(union(leafRefs())),
		layout: _enum(["column", "row"]).optional()
	}),
	component: "group"
});
const detailSelected = number$1().int().nonnegative().optional();
markReactive(detailSelected);
const Detail = defineComponent({
	name: "Detail",
	description: "Shows only the child at the index in selected, and none while selected is empty. Give selected the same $variable as the Carousel, Tabs or Chips the person picks from, and tapping an option swaps what shows with no new message. Write the children in the order of the options",
	props: object({
		children: array$1(union([...leafRefs(), Group.ref])).min(1),
		selected: detailSelected
	}),
	component: "detail"
});
const Card = defineComponent({
	name: "Card",
	description: "A titled container; the app it comes from can be shown in its corner",
	props: object({
		children: array$1(union([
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
	props: object({ children: array$1(union([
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
		message: e.message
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
