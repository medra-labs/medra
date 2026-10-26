// Why Medra bets on each thing, told the same way on each bet's page: what we see today and what we bet on. Personalization runs through all three.
export type BetKey = "agents" | "software" | "knows";
export type BetStory = { now: string; bet: string };

export const betLabels = {
  es: { now: "Lo que vemos", bet: "Nuestra apuesta" },
  en: { now: "What we see", bet: "What we bet on" },
};

export const betStories: Record<"es" | "en", Record<BetKey, BetStory>> = {
  es: {
    agents: {
      now: "Hoy los agentes viven en el ordenador, y hay que saber montarlos.",
      bet: "Los queremos en el móvil, listos para cualquiera y ajustados a cómo vive.",
    },
    software: {
      now: "Cada vez más gente se hace sus propias herramientas, casi siempre programando en un ordenador.",
      bet: "Queremos que cualquiera tenga apps hechas para cómo vive, pedidas con sus palabras desde el móvil.",
    },
    knows: {
      now: "El móvil sabe mucho de ti, sobre todo para que lo uses más tiempo.",
      bet: "Queremos que lo que sabe sirva para ayudarte, porque es lo que hace tuyo todo lo demás.",
    },
  },
  en: {
    agents: {
      now: "Today agents live on computers, and you need to know how to set them up.",
      bet: "We want them on the phone, ready for anyone and fitted to how they live.",
    },
    software: {
      now: "More and more people build their own tools, almost always by coding on a computer.",
      bet: "We want anyone to have apps made for how they live, asked for in their own words from the phone.",
    },
    knows: {
      now: "Your phone knows a lot about you, mostly to keep you on it longer.",
      bet: "We want what it knows to help you, because that is what makes everything else yours.",
    },
  },
};
