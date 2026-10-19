import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { ImageUrl, Page, Piece, SANDBOX_MAX } from "./index.ts";

describe("the pieces apps are made of", () => {
  it("parses the shared fixture, which the Android tests read too", () => {
    const raw = JSON.parse(readFileSync(new URL("../fixtures/apps.json", import.meta.url), "utf8"));
    const result = Page.safeParse(raw);
    expect(result.success ? [] : result.error.issues).toEqual([]);
  });

  it("keeps a calendar to one month and its values to shares", () => {
    const days = (n: number) => Array.from({ length: n }, () => 0);
    expect(Piece.safeParse({ type: "calendar", values: days(30), first: 0 }).success).toBe(true);
    expect(Piece.safeParse({ type: "calendar", values: days(20), first: 0 }).success).toBe(false);
    expect(Piece.safeParse({ type: "calendar", values: [...days(29), 2], first: 0 }).success).toBe(false);
    expect(Piece.safeParse({ type: "calendar", values: days(30), first: 7 }).success).toBe(false);
  });

  it("takes a sandbox part with its tools, and refuses one too big or with a tool that is not a name", () => {
    expect(Piece.safeParse({ type: "sandbox", html: "<b>x</b>", tools: ["weather", "network:api.open-meteo.com"] }).success).toBe(true);
    expect(Piece.safeParse({ type: "sandbox", html: "" }).success).toBe(false);
    expect(Piece.safeParse({ type: "sandbox", html: "x".repeat(SANDBOX_MAX + 1) }).success).toBe(false);
    expect(Piece.safeParse({ type: "sandbox", html: "x", tools: ["network:http://x.com"] }).success).toBe(false);
    expect(Piece.safeParse({ type: "sandbox", html: "x", tools: ["Weather Tool"] }).success).toBe(false);
    expect(Piece.safeParse({ type: "sandbox", html: "x", layout: "popup" }).success).toBe(false);
  });
});

describe("pictures from the web", () => {
  it("parses the shared fixture, which the Android tests read too", () => {
    const raw = JSON.parse(readFileSync(new URL("../fixtures/images.json", import.meta.url), "utf8"));
    const result = Page.safeParse(raw);
    expect(result.success ? [] : result.error.issues).toEqual([]);
  });

  it("accepts https links only", () => {
    expect(ImageUrl.safeParse("https://example.com/a.jpg").success).toBe(true);
    for (const bad of ["http://example.com/a.jpg", "file:///etc/hosts", "data:image/png;base64,AAAA", "javascript:alert(1)", "example.com/a.jpg", "", "https://"]) {
      expect(ImageUrl.safeParse(bad).success, bad).toBe(false);
    }
  });

  it("rejects an image that is not https on a row, a carousel item and a photo", () => {
    expect(Piece.safeParse({ type: "row", title: "x", image: "http://example.com/a.jpg" }).success).toBe(false);
    expect(Piece.safeParse({ type: "carousel", items: [{ title: "a", image: "ftp://x/y" }, { title: "b" }] }).success).toBe(false);
    expect(Piece.safeParse({ type: "photo", image: "http://example.com/a.jpg" }).success).toBe(false);
  });

  it("keeps a photo by name valid and needs a name or an image", () => {
    expect(Piece.safeParse({ type: "photo", name: "glove1" }).success).toBe(true);
    expect(Piece.safeParse({ type: "photo", image: "https://example.com/a.jpg" }).success).toBe(true);
    expect(Piece.safeParse({ type: "photo", alt: "nothing to show" }).success).toBe(false);
    expect(Piece.safeParse({ type: "photo", name: "" }).success).toBe(false);
  });

  it("takes a find of 1 to 120 characters on a row, a carousel item and a photo", () => {
    const long = "x".repeat(121);
    expect(Piece.safeParse({ type: "row", title: "x", find: "Alfama Lisbon" }).success).toBe(true);
    expect(Piece.safeParse({ type: "carousel", items: [{ title: "a", find: "Alfama" }, { title: "b" }] }).success).toBe(true);
    expect(Piece.safeParse({ type: "photo", find: "Alfama Lisbon" }).success).toBe(true);
    expect(Piece.safeParse({ type: "photo", find: "x".repeat(120) }).success).toBe(true);
    expect(Piece.safeParse({ type: "row", title: "x", find: "" }).success).toBe(false);
    expect(Piece.safeParse({ type: "row", title: "x", find: long }).success).toBe(false);
    expect(Piece.safeParse({ type: "photo", find: long }).success).toBe(false);
  });
});
