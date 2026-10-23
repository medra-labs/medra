import { describe, expect, it } from "vitest";
import { Icon, LeadIcon, leadIcon, lucideName } from "./index.ts";
import { LUCIDE_ICONS } from "./lucide.ts";

describe("the icons a piece can have", () => {
  it("are every Lucide icon, the weather's skies among them", () => {
    for (const name of ["cloud", "cloud-sun", "cloud-moon", "cloud-fog", "cloud-drizzle", "cloud-lightning", "snowflake", "glass-water"]) {
      expect(Icon.safeParse(name).success, name).toBe(true);
    }
    expect(LUCIDE_ICONS.length).toBeGreaterThan(1800);
    for (const name of LUCIDE_ICONS) expect(Icon.safeParse(name).success, name).toBe(true);
  });

  it("take an old name as the icon it still means, and refuse a name Lucide does not have", () => {
    expect(Icon.safeParse("smile").success).toBe(true);
    expect(lucideName("smile")).toBe("face-slightly-smiling");
    expect(lucideName("sliders")).toBe("sliders-horizontal");
    expect(lucideName("cloud-sun")).toBe("cloud-sun");
    expect(Icon.safeParse("not-an-icon").success).toBe(false);
    expect(lucideName("not-an-icon")).toBeUndefined();
  });
});

describe("the icon a row or a card leads with", () => {
  it("is any icon but the send arrow", () => {
    for (const name of ["arrow-up", "trending-up", "cloud-sun", "snowflake"]) expect(LeadIcon.safeParse(name).success, name).toBe(name !== "arrow-up");
  });

  it("is drawn as nothing when an older screen led with the send arrow, and as itself otherwise", () => {
    expect(leadIcon("arrow-up")).toBeUndefined();
    expect(leadIcon("trending-up")).toBe("trending-up");
    expect(leadIcon(undefined)).toBeUndefined();
  });
});
