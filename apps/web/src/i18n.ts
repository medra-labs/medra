import { ref } from "vue";

// The landing is written in English and in Spanish. The demo and the sample screens stay in English for now.
export type Lang = "en" | "es";

function initial(): Lang {
  const asked = new URLSearchParams(location.search).get("lang");
  if (asked === "es" || asked === "en") return asked;
  try {
    const saved = localStorage.getItem("lang");
    if (saved === "es" || saved === "en") return saved;
  } catch {
    // Storage can be blocked. The page works without it.
  }
  return navigator.language.toLowerCase().startsWith("es") ? "es" : "en";
}

export const lang = ref<Lang>(initial());
document.documentElement.lang = lang.value;

export function setLang(next: Lang) {
  lang.value = next;
  document.documentElement.lang = next;
  try {
    localStorage.setItem("lang", next);
  } catch {
    // Same as above.
  }
}
