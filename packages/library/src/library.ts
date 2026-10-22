import { action, createLibrary, defineAction, defineComponent, markReactive } from "@openuidev/lang-core";
import { z } from "zod";
import { OpenParams, Piece } from "@medra/contract";
import { descriptions } from "./descriptions.ts";

// The library is derived from the contract, so a piece added there shows up here and the two cannot drift.
// What changes on the way: `type` and `id` go away (the component name is the type), a step index `to` becomes
// an action on the pieces that are pressed, and required props move in front of optional ones, which the
// language requires of positional arguments.

type Def = { type?: string; innerType?: z.ZodType; element?: z.ZodType; shape?: Record<string, z.ZodType>; checks?: unknown[] };
const def = (s: z.ZodType) => (s as unknown as { def: Def }).def;

// Nested items cannot carry `to`: a step index means nothing outside a scripted scene.
function strip(s: z.ZodType): z.ZodType {
  const d = def(s);
  if (d.type === "optional") return strip(d.innerType!).optional();
  if (d.type === "array") {
    const out = z.array(strip(d.element!));
    return d.checks?.length ? out.check(...(d.checks as Parameters<typeof out.check>)) : out;
  }
  if (d.type === "object") return z.object(Object.fromEntries(Object.entries(d.shape!).filter(([k, v]) => !hiddenProps.has(k) && !isStepIndex(k, v)).map(([k, v]) => [k, strip(v)])));
  if (d.type === "union") return s; // the form fields: a discriminated union with no `to` inside
  return s;
}

// Photos and maps are named from a collection the app keeps, and the model is not given that list, so it would
// invent names. The maps and the `photo` name stay out of what the model can write until the collection is part of
// the prompt. What it can use is `find`, the words for a picture the app looks up, and `image`, a link a tool returned: on the photo piece they replace the name.
const hiddenPieces = new Set(["map"]);
const hiddenProps = new Set(["photo"]);
const hiddenOn: Record<string, Set<string>> = { photo: new Set(["name"]) };
const requiredOn: Record<string, Set<string>> = { photo: new Set(["find"]) };

const isOptional = (s: z.ZodType) => def(s).type === "optional";

// A list of objects whose items each take an optional action, as their last field.
function withItemAction(s: z.ZodType): z.ZodType {
  const d = def(s);
  const shape = def(d.element!).shape!;
  const out = z.array(z.object({ ...shape, action: action().optional() }));
  return d.checks?.length ? out.check(...(d.checks as Parameters<typeof out.check>)) : out;
}
// A step index is an optional integer. The timeline's `to` is a time and stays.
const isStepIndex = (k: string, s: z.ZodType) => k === "to" && isOptional(s);

// Containers take other pieces. A card holds the leaves and groups, a group holds the leaves.
type Built = ReturnType<typeof defineComponent>;
const built = new Map<string, Built>();
const leaves: string[] = [];
const pressed = new Set(["button", "row"]);
// Pieces pressed since screens were already written with them: their action comes last, so the positions of their other
// arguments stay as they were.
const pressedLast = new Set(["photo"]);
// Items inside a piece that can carry an action of their own, by piece and prop: a carousel card that opens its page.
const pressedItems: Record<string, string> = { carousel: "items" };
// Props that take a `$variable` and write the person's change back to it (two-way binding). The prompt prints them as
// `$binding<type>`, and the Kotlin reader finds them there.
const bound: Record<string, Set<string>> = {
  choice: new Set(["selected"]),
  tabs: new Set(["selected"]),
  chips: new Set(["selected"]),
  carousel: new Set(["selected"]),
  checklist: new Set(["ticked"]),
  days: new Set(["selected"]),
  slots: new Set(["selected"]),
  tags: new Set(["picked"]),
};

const options = (Piece as unknown as { def: { getter: () => { options: z.ZodObject[] } } }).def.getter().options;

for (const o of options) {
  const type = (def(o.shape.type) as unknown as { values: string[] }).values[0]!;
  if (type === "card" || type === "group" || type === "detail" || hiddenPieces.has(type)) continue;
  const entries = Object.entries(o.shape)
    .filter(([k, v]) => k !== "type" && k !== "id" && !hiddenProps.has(k) && !hiddenOn[type]?.has(k) && !isStepIndex(k, v))
    .map(([k, v]): [string, z.ZodType] => [k, requiredOn[type]?.has(k) && isOptional(v) ? def(v).innerType! : v]);
  const shape: Record<string, z.ZodType> = {};
  const required = entries.filter(([, v]) => !isOptional(v));
  const optional = entries.filter(([, v]) => isOptional(v));
  for (const [k, v] of required) shape[k] = strip(v);
  if (pressed.has(type)) shape.action = action().optional();
  const items = pressedItems[type];
  if (items && shape[items]) shape[items] = withItemAction(shape[items]!);
  for (const [k, v] of optional) shape[k] = strip(v);
  if (pressedLast.has(type)) shape.action = action().optional();
  // An optional prop got a wrapper of its own in strip(), and a required one is the contract's schema: the mark on it is harmless.
  for (const k of bound[type] ?? []) markReactive(shape[k]!);
  const name = type[0]!.toUpperCase() + type.slice(1);
  built.set(type, defineComponent({ name, props: z.object(shape), description: descriptions[type as keyof typeof descriptions], component: type }));
  leaves.push(type);
}

const leafRefs = () => leaves.map((t) => built.get(t)!.ref);
const Group = defineComponent({
  name: "Group",
  description: "Puts pieces side by side or one under another",
  props: z.object({ children: z.array(z.union(leafRefs() as unknown as [z.ZodType, ...z.ZodType[]])), layout: z.enum(["column", "row"]).optional() }),
  component: "group",
});
// A block that shows one of its children: the one at the index in `selected`. With a $variable there, a Carousel, Tabs or
// Chips that writes the same variable decides what shows, and nothing goes back to the assistant.
const detailSelected = z.number().int().nonnegative().optional();
markReactive(detailSelected);
const Detail = defineComponent({
  name: "Detail",
  description:
    "Shows only the child at the index in selected, and none while selected is empty. Give selected the same $variable as the Carousel, Tabs or Chips the person picks from, and tapping an option swaps what shows with no new message. Write the children in the order of the options",
  props: z.object({
    children: z.array(z.union([...leafRefs(), Group.ref] as unknown as [z.ZodType, ...z.ZodType[]])).min(1),
    selected: detailSelected,
  }),
  component: "detail",
});
const Card = defineComponent({
  name: "Card",
  description: "A titled container; the app it comes from can be shown in its corner",
  props: z.object({
    children: z.array(z.union([...leafRefs(), Group.ref, Detail.ref] as unknown as [z.ZodType, ...z.ZodType[]])),
    title: z.string().optional(),
    app: z.enum(["whatsapp", "gmail", "calendar", "maps", "moodle", "telegram"]).optional(),
  }),
  component: "card",
});

// The whole answer: texts and screens one after another, with no frame of its own. It is the root of every
// reply, and a card or a group inside it holds a block that should look like one.
const Reply = defineComponent({
  name: "Reply",
  description: "The whole answer: plain texts and screens one after another, with no frame",
  props: z.object({ children: z.array(z.union([...leafRefs(), Card.ref, Group.ref, Detail.ref] as unknown as [z.ZodType, ...z.ZodType[]])) }),
  component: "reply",
});

export const components = [...leaves.map((t) => built.get(t)!), Card, Group, Detail, Reply];

// Medra's own actions, from the contract (packages/contract/src/actions.ts).
const Open = defineAction({
  name: "Open",
  description: "Opens a page about this one thing over the conversation, with back. title names it, what says what the page shows with the thing's own details, context carries the facts it must keep",
  params: OpenParams,
});
export const actions = [Open];

export function medraLibrary(root = "Reply") {
  return createLibrary({ components, root, actions });
}
