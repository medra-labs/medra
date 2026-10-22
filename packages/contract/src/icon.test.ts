import { describe, expect, it } from "vitest";
import { Icon, LeadIcon, leadIcon } from "./index.ts";

describe("the icon a row or a card leads with", () => {
  it("is any icon but the send arrow", () => {
    for (const name of Icon.options) expect(LeadIcon.safeParse(name).success, name).toBe(name !== "arrow-up");
  });

  it("is drawn as nothing when an older screen led with the send arrow, and as itself otherwise", () => {
    expect(leadIcon("arrow-up")).toBeUndefined();
    expect(leadIcon("trending-up")).toBe("trending-up");
    expect(leadIcon(undefined)).toBeUndefined();
  });
});
