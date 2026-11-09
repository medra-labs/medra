import type { Piece } from "@medra/contract";
import type { Lang } from "./i18n";

// Everything the landing says, in both languages. The sample screens are in the same language as the text.
export const repo = "https://github.com/JoseEstevez520/medra";

export interface LandingCopy {
  nav: { how: string; where: string; library: string; demo: string; other: string };
  hero: { question: string; sub: string; more: string };
  what: { title: string; p: [string, string, string] };
  bets: { title: string; items: [[string, string], [string, string], [string, string]] };
  holds: { title: string; items: [string, string][] };
  how: { title: string; steps: [[string, string], [string, string], [string, string], [string, string], [string, string]] };
  works: {
    title: string;
    models: [string, string];
    base: [string, string];
    adapters: [string, string, string, string, string, string];
    small: [string, string];
    smallRows: [string, string][];
    where: [string, string];
    agents: [string, string];
    skills: [string, string];
    teams: [string, string];
    mini: [string, string];
    connections: [string, string];
  };
  adapts: { title: string; h: [string, string, string]; p: [string, string, string] };
  setting: { title: string; p: [string, string, string] };
  today: { title: string; cards: [string, string][] };
  demo: { title: string; text: string; cta: string };
  stands: { title: string; stops: [{ when: string; text: string }, { when: string; text: string }, { when: string; text: string }] };
  name: [string, string, string];
  foot: string;
  github: { title: string; text: string; cta: string };
  terms: Record<string, { title: string; text: string }>;
  pieces: {
    note: Piece;
    sleep: Piece;
    agent: Piece;
    small: Piece;
    adaptsWhat: Piece;
    adaptsLearn: Piece;
    foresee: Piece;
    adaptsCheck: Piece;
    where: Piece;
    settings: Piece;
    skill: Piece;
    team: Piece;
    miniapp: Piece;
    connections: Piece;
  };
}

const en: LandingCopy = {
  nav: { how: "Our bet", where: "Where it stands", library: "Library", demo: "Demo", other: "ES" },
  hero: {
    question: "How would an operating system work if people and AI were meant to live together?",
    sub: "An open question, explored by building one.",
    more: "Read on",
  },
  what: {
    title: "What is Medra?",
    p: [
      "Medra is the exploration of how we should relate to technology.",
      "AI is already part of the day, for some people more than for others, and the potential of new advances to change the world is easy to see. Given that, what would it be like to rebuild an operating system under this new paradigm?",
      "Medra works under that question, first by building an Android launcher. It brings together AI agents, generative interfaces, personalization and custom software. All of it follows one belief: technology should make people's lives better.",
    ],
  },
  bets: {
    title: "Our bet",
    items: [
      ["Agents on the phone, within everyone's reach", "Agents with memory and tools, without a computer and without knowing how to set them up."],
      ["Software made for each person", "Ask for an app from the phone and Medra builds it, made for you."],
      ["It learns you and gets ahead", "From what you let it see, it notices how you live and tells you before you ask."],
    ],
  },
  holds: {
    title: "What holds it up",
    items: [
      ["Specialised models", "Small models where they are enough, an LLM where it adds something."],
      ["Everything is a setting", "Every piece can be turned off, you decide how much it does alone and what it sees, and your data lives on your server."],
      ["You choose what it connects to", "The more you let it see, the more it can do, and it works with nothing connected too."],
      ["Your apps stay", "Agents work next to them."],
    ],
  },
  how: {
    title: "Our bet",
    steps: [
      ["Mixed initiative", "You ask, it proposes, or it works on its own."],
      ["Adjustable autonomy", "You set how much an agent does on its own."],
      ["Chosen connections", "It knows only what you connect."],
      ["Personalization", "It learns from what you do."],
      ["Your apps stay", "Agents work next to them."],
    ],
  },
  works: {
    title: "What it works with",
    models: ["Models", "Models for specific jobs, as [[lora|LoRA]] adapters over one shared base model."],
    base: ["One base model", "small, shared"],
    adapters: ["Router", "Classifier", "Watcher", "Memory", "Messages", "Interface"],
    small: ["Small models", "Small models for single jobs: listening, looking at an image, routing, sorting notifications. Many run on the phone."],
    smallRows: [["Listens", "speech, wake word"], ["Sees", "describes images"], ["Routes", "picks the model"], ["Sorts", "notifications"], ["Learns", "from what you undo"]],
    where: ["Where it runs", "Each task runs on the phone, on your computer or in the cloud, chosen by privacy, battery, connection and cost. You can fix any task to one place."],
    agents: ["Agents", "Agents with a job, tools and memory. You hire one for a period, and it asks before it acts."],
    skills: ["Skills", "Routines the system learns from what you repeat. They act and tell you afterwards."],
    teams: ["Teams of agents", "Agents working together while you watch. You can step in."],
    mini: ["Mini-apps", "Small apps made for what you ask, each with its own data. An agent plans one with you and builds it, and it shows up on your home."],
    connections: ["Connections", "What you choose to connect: a watch, a messaging app, the calendar. It works with none."],
  },
  adapts: {
    title: "How it adapts",
    h: ["What it adapts", "What it learns from", "How it is kept in check"],
    p: [
      "What is shown and when, how the screen looks, and how much the system does by itself.",
      "What you accept, dismiss, undo and edit. It never asks for a rating.",
      "Rules set the limits. Every change is recorded and can be undone.",
    ],
  },
  setting: {
    title: "Everything is a setting",
    p: [
      "Models, prompts, limits, the look, how much an agent does alone and what it can see.",
      "Each one has a value and a say over who may change it: you, a suggestion or the system. Profiles for most people, an advanced mode for every value.",
      "Each change is recorded and can be undone.",
    ],
  },
  today: {
    title: "What it does today",
    cards: [
      ["Memory", "Each line keeps where it came from and since when it holds. You can invalidate it and bring it back."],
      ["What it knows about you", "Facts, places, preferences, notes and proposals, in one place. You can correct each one."],
      ["Your day", "From optional location points, visits and usual places, named through Google Places or OpenStreetMap. When unsure, it asks once."],
      ["Search and routing", "Searches your notes by their words and by their meaning. Each notification goes to the agent it belongs to."],
      ["Learned form", "Length, how visual and when to interrupt, learned per context. A monthly check for sycophancy."],
      ["On the phone", "Reads the text in a photo, speaks, listens and translates on the device. Each one with your permission."],
    ],
  },
  demo: {
    title: "The demo",
    text: "Scripted moments with sample data: rain on the walk home, hiring an agent, a screen made for a request. No model runs behind it.",
    cta: "Open the demo",
  },
  stands: {
    title: "Where it stands",
    stops: [
      { when: "Now", text: "An Android launcher and your own server, tested toward v1" },
      { when: "Next", text: "Learned models start deciding once there is enough data" },
      { when: "Later", text: "Agents and small models that work for you and learn from you" },
    ],
  },
  name: ["The name comes from the Galician word ", "medrar", ", to grow. A person and their agents get better together."],
  foot: "Medra is a working name and a personal project.",
  github: {
    title: "Medra on GitHub",
    text: "The design notes, the decisions and the code of this page are in the repository.",
    cta: "Open the repository",
  },
  terms: {
    lora: { title: "LoRA", text: "A small set of extra weights, trained for one job and added to a base model." },
  },
  pieces: {
    note: { type: "note", title: "Memory / study.md", lines: [{ text: "# Study" }, { text: "- Studies in the morning, before 10:00", changed: true }, { text: "- Likes 45 minute blocks" }] },
    sleep: {
      type: "card",
      children: [
        { type: "line", label: "Hours slept, October", values: [6.8, 7.1, 6.2, 5.9, 7.4, 7, 7.6, 6.5, 7.2, 7.8], labels: ["1 Oct", "15 Oct"], unit: " h" },
        { type: "group", layout: "row", children: [{ type: "stat", label: "Average", value: "7.0 h", delta: "+0.3" }, { type: "tabs", options: [{ label: "Week", selected: true }, { label: "Month" }] }] },
      ],
    },
    agent: {
      type: "card",
      children: [{ type: "profile", name: "Quizzer", role: "Hired until 6 Nov", status: "working", facts: [{ icon: "file-text", text: "Your notes" }, { icon: "lock", text: "Stays here" }], voice: "I read 14 notes and wrote 12 questions." }],
    },
    small: {
      type: "card",
      children: [
        { type: "row", title: "Listens", text: "Speech and the wake word", meta: "phone", icon: "mic" },
        { type: "row", title: "Sees", text: "Describes and sorts photos", meta: "phone", icon: "image" },
        { type: "row", title: "Routes", text: "Picks the model for each request", meta: "phone", icon: "git-branch" },
        { type: "row", title: "Sorts", text: "What reaches you, and what waits", meta: "phone", icon: "list-filter" },
        { type: "row", title: "Learns", text: "From what you accept or undo", meta: "phone", icon: "sparkles" },
      ],
    },
    adaptsWhat: {
      type: "card",
      children: [
        { type: "row", title: "What is shown", text: "and when", meta: "home", icon: "layout-grid" },
        { type: "row", title: "How it looks", text: "cards or chat, dense or clean", meta: "screen", icon: "sliders" },
        { type: "row", title: "How much it does alone", text: "ask first, or act and tell", meta: "skills", icon: "zap" },
      ],
    },
    foresee: {
      type: "card",
      children: [
        { type: "row", title: "You train Tuesdays and Thursdays", text: "at 19:00", meta: "location", icon: "map-pin" },
        { type: "callout", title: "Thursday, 18:30", text: "You leave for training in 15 minutes." },
      ],
    },
    adaptsLearn: {
      type: "card",
      children: [
        { type: "group", layout: "row", children: [{ type: "stat", label: "Accepted", value: "9" }, { type: "stat", label: "Dismissed", value: "2" }, { type: "stat", label: "Undone", value: "0" }] },
        { type: "row", title: "Undoing counts the most", text: "It never asks for a rating", icon: "undo" },
      ],
    },
    adaptsCheck: {
      type: "card",
      children: [
        { type: "callout", title: "Let skills act on their own?", text: "You accepted 9 of the last 10." },
        { type: "group", layout: "row", children: [{ type: "button", label: "Yes, tell me after", to: 0 }, { type: "button", label: "Keep asking", kind: "soft", to: 0 }] },
      ],
    },
    where: {
      type: "card",
      children: [
        { type: "choice", label: "Summarise my notes", options: ["Phone", "My PC", "Cloud"], selected: 1 },
        { type: "choice", label: "Compare two prices", options: ["Phone", "My PC", "Cloud"], selected: 2 },
        { type: "row", title: "The router picks by", text: "Privacy, battery, connection and cost", icon: "git-branch" },
      ],
    },
    settings: {
      type: "card",
      children: [
        { type: "choice", label: "Everything", options: ["Stable", "Adapts"], selected: 1 },
        { type: "row", title: "Home", text: "Clean cards", meta: "adapts" },
        { type: "row", title: "Skills act on their own", text: "Ask first", meta: "suggests" },
        { type: "row", title: "Weekend reminders", text: "Off", meta: "fixed" },
        { type: "row", title: "Where models run", text: "My PC", meta: "fixed" },
        { type: "choice", label: "Profile", options: ["Private", "Balanced", "Open"], selected: 1 },
      ],
    },
    skill: {
      type: "card",
      children: [
        { type: "row", title: "Weekly summary", text: "Fridays at 17:00", meta: "acts, tells you", icon: "notebook-text" },
        { type: "row", title: "Morning briefing", text: "Weekdays at 7:30", meta: "acts, tells you", icon: "sun" },
        { type: "row", title: "Sort my receipts", text: "When one arrives", meta: "asks first", icon: "file-text" },
      ],
    },
    team: {
      type: "card",
      children: [
        {
          type: "chat",
          messages: [
            { from: "other", agent: true, name: "Quizzer", text: "You missed 4 about joins. I need two hours with you." },
            { from: "other", agent: true, name: "Planner", text: "Thursday 17:00 is free. Blocking it." },
          ],
        },
      ],
    },
    miniapp: {
      type: "card",
      children: [
        { type: "stat", label: "Gym, this week", value: "4" },
        { type: "bars", values: [1, 0, 1, 0, 1, 1, 0], labels: ["M", "T", "W", "T", "F", "S", "S"], highlight: 5 },
      ],
    },
    connections: {
      type: "card",
      children: [
        { type: "row", title: "Watch", text: "Sleep", meta: "on", icon: "watch", tone: "ok" },
        { type: "row", title: "WhatsApp", text: "Sees who writes", meta: "off", app: "whatsapp" },
        { type: "row", title: "Calendar", text: "Finds free time", meta: "off", app: "calendar" },
      ],
    },
  },
};

const es: LandingCopy = {
  nav: { how: "Apuesta", where: "Dónde estamos", library: "Biblioteca", demo: "Demo", other: "EN" },
  hero: {
    question: "¿Cómo funcionaría un sistema operativo si las personas y la IA estuvieran hechas para convivir?",
    sub: "Una pregunta abierta, explorada construyéndola.",
    more: "Seguir leyendo",
  },
  what: {
    title: "¿Qué es Medra?",
    p: [
      "Medra es la exploración de cómo deberíamos relacionarnos con la tecnología.",
      "La IA ya forma parte del día, para unos más y para otros menos, y se ve el potencial de los nuevos avances para cambiar el mundo. Visto esto, ¿cómo sería rehacer un sistema operativo bajo este nuevo paradigma?",
      "Medra trabaja bajo esa pregunta, en primera instancia desarrollando un launcher para Android. Reúne agentes de IA, generative UI, personalización y software a medida. Todo ello parte de una creencia: la tecnología debería mejorar la vida de las personas.",
    ],
  },
  bets: {
    title: "Nuestra apuesta",
    items: [
      ["Agentes en el móvil, al alcance de todos", "Agentes con memoria y herramientas, sin un ordenador y sin saber montarlos."],
      ["Software hecho para cada persona", "Pides una app desde el móvil y Medra la hace a tu medida."],
      ["Te conoce y se adelanta", "Con lo que le dejas ver, nota cómo vives y te avisa antes de que se lo pidas."],
    ],
  },
  holds: {
    title: "Lo que lo sostiene",
    items: [
      ["Modelos específicos", "Modelos pequeños donde bastan, un LLM donde aporta."],
      ["Todo es un ajuste", "Cada pieza se apaga, tú decides cuánto hace solo y qué ve, y tus datos viven en tu servidor."],
      ["Tú eliges qué conecta", "Cuanto más le dejas ver, más puede hacer, y sin conectar nada también funciona."],
      ["Tus apps se quedan", "Los agentes trabajan a su lado."],
    ],
  },
  how: {
    title: "Nuestra apuesta",
    steps: [
      ["Iniciativa compartida", "Tú pides, propone o trabaja por su cuenta."],
      ["Autonomía ajustable", "Tú decides cuánto hace un agente por su cuenta."],
      ["Conexiones elegidas", "Solo sabe lo que conectas."],
      ["Personalización", "Aprende de lo que haces."],
      ["Tus apps se quedan", "Los agentes trabajan a su lado."],
    ],
  },
  works: {
    title: "Con qué trabaja",
    models: ["Modelos", "Modelos para tareas concretas, como adaptadores [[lora|LoRA]] sobre un modelo base compartido."],
    base: ["Un modelo base", "pequeño y compartido"],
    adapters: ["Router", "Clasificador", "Vigilante", "Memoria", "Mensajes", "Interfaz"],
    small: ["Modelos pequeños", "Modelos pequeños para una sola tarea: escuchar, mirar una imagen, enrutar, ordenar notificaciones. Muchos corren en el móvil."],
    smallRows: [["Escucha", "voz, palabra de activación"], ["Mira", "describe imágenes"], ["Enruta", "elige el modelo"], ["Ordena", "notificaciones"], ["Aprende", "de lo que deshaces"]],
    where: ["Dónde corre", "Cada tarea corre en el móvil, en tu ordenador o en la nube, según privacidad, batería, conexión y coste. Puedes fijar cualquier tarea en un sitio."],
    agents: ["Agentes", "Agentes con una tarea, herramientas y memoria. Contratas uno por un periodo y pregunta antes de actuar."],
    skills: ["Skills", "Rutinas que el sistema aprende de lo que repites. Actúan y te avisan después."],
    teams: ["Equipos de agentes", "Agentes que trabajan juntos mientras tú miras. Puedes intervenir."],
    mini: ["Mini-apps", "Apps pequeñas hechas para lo que pides, cada una con sus propios datos. Un agente lo planea contigo y la construye, y aparece en tu inicio."],
    connections: ["Conexiones", "Lo que eliges conectar: un reloj, una app de mensajería, el calendario. Funciona sin ninguna."],
  },
  adapts: {
    title: "Cómo se adapta",
    h: ["Qué adapta", "De qué aprende", "Cómo se mantiene bajo control"],
    p: [
      "Qué se muestra y cuándo, cómo se ve la pantalla y cuánto hace el sistema por su cuenta.",
      "Lo que aceptas, descartas, deshaces y editas. Nunca pide una valoración.",
      "Las reglas ponen los límites. Cada cambio se registra y se puede deshacer.",
    ],
  },
  setting: {
    title: "Todo es un ajuste",
    p: [
      "Los modelos, los prompts, los límites, el aspecto, cuánto hace un agente solo y lo que puede ver.",
      "Cada uno tiene un valor y una decisión sobre quién puede cambiarlo: tú, una sugerencia o el sistema. Perfiles para la mayoría, un modo avanzado para cada valor.",
      "Cada cambio se registra y se puede deshacer.",
    ],
  },
  today: {
    title: "Qué hace hoy",
    cards: [
      ["Memoria", "Cada línea guarda de dónde viene y desde cuándo vale. Puedes invalidarla y recuperarla."],
      ["Lo que sé de ti", "Hechos, lugares, preferencias, notas y propuestas, en un sitio. Cada uno se puede corregir."],
      ["Tu día", "Con puntos de ubicación opcionales, visitas y sitios habituales, con nombre de Google Places u OpenStreetMap. Si duda, pregunta una vez."],
      ["Buscar y enrutar", "Busca en tus notas por palabras y por significado. Cada notificación va al agente al que le toca."],
      ["Forma aprendida", "Largo, cuánto visual y cuándo interrumpir, aprendido en cada contexto. Una prueba mensual de complacencia."],
      ["En el móvil", "Lee el texto de una foto, habla, escucha y traduce en el propio móvil. Cada cosa, con tu permiso."],
    ],
  },
  demo: {
    title: "La demo",
    text: "Momentos guionizados con datos de ejemplo: lluvia de camino a casa, contratar un agente, una pantalla hecha para una petición. No hay ningún modelo detrás. Por ahora está en inglés.",
    cta: "Abrir la demo",
  },
  stands: {
    title: "Dónde estamos",
    stops: [
      { when: "Ahora", text: "Un launcher de Android y tu propio servidor, en pruebas hacia la v1" },
      { when: "Después", text: "Los modelos aprendidos empiezan a decidir cuando haya datos" },
      { when: "Más adelante", text: "Agentes y modelos pequeños que trabajan para ti y aprenden de ti" },
    ],
  },
  name: ["El nombre viene de la palabra gallega ", "medrar", ", crecer. Una persona y sus agentes mejoran juntos."],
  foot: "Medra es un nombre de trabajo y un proyecto personal.",
  github: {
    title: "Medra en GitHub",
    text: "Las notas de diseño, las decisiones y el código de esta página están en el repositorio.",
    cta: "Abrir el repositorio",
  },
  terms: {
    lora: { title: "LoRA", text: "Un conjunto pequeño de pesos adicionales, entrenado para una tarea y añadido a un modelo base." },
  },
  pieces: {
    note: { type: "note", title: "Memoria / estudio.md", lines: [{ text: "# Estudio" }, { text: "- Estudia por la mañana, antes de las 10:00", changed: true }, { text: "- Prefiere bloques de 45 minutos" }] },
    sleep: {
      type: "card",
      children: [
        { type: "line", label: "Horas dormidas, octubre", values: [6.8, 7.1, 6.2, 5.9, 7.4, 7, 7.6, 6.5, 7.2, 7.8], labels: ["1 oct", "15 oct"], unit: " h" },
        { type: "group", layout: "row", children: [{ type: "stat", label: "Media", value: "7,0 h", delta: "+0,3" }, { type: "tabs", options: [{ label: "Semana", selected: true }, { label: "Mes" }] }] },
      ],
    },
    agent: {
      type: "card",
      children: [{ type: "profile", name: "Quizzer", role: "Contratado hasta el 6 nov", status: "working", facts: [{ icon: "file-text", text: "Tus notas" }, { icon: "lock", text: "Se queda aquí" }], voice: "Leí 14 notas y escribí 12 preguntas." }],
    },
    small: {
      type: "card",
      children: [
        { type: "row", title: "Escucha", text: "Voz y palabra de activación", meta: "móvil", icon: "mic" },
        { type: "row", title: "Mira", text: "Describe y ordena fotos", meta: "móvil", icon: "image" },
        { type: "row", title: "Enruta", text: "Elige el modelo de cada petición", meta: "móvil", icon: "git-branch" },
        { type: "row", title: "Ordena", text: "Lo que te llega y lo que espera", meta: "móvil", icon: "list-filter" },
        { type: "row", title: "Aprende", text: "De lo que aceptas o deshaces", meta: "móvil", icon: "sparkles" },
      ],
    },
    adaptsWhat: {
      type: "card",
      children: [
        { type: "row", title: "Qué se muestra", text: "y cuándo", meta: "inicio", icon: "layout-grid" },
        { type: "row", title: "Cómo se ve", text: "tarjetas o chat, denso o limpio", meta: "pantalla", icon: "sliders" },
        { type: "row", title: "Cuánto hace solo", text: "preguntar antes, o actuar y avisar", meta: "skills", icon: "zap" },
      ],
    },
    foresee: {
      type: "card",
      children: [
        { type: "row", title: "Entrenas martes y jueves", text: "a las 19:00", meta: "ubicación", icon: "map-pin" },
        { type: "callout", title: "Jueves, 18:30", text: "Sales en 15 minutos para entrenar." },
      ],
    },
    adaptsLearn: {
      type: "card",
      children: [
        { type: "group", layout: "row", children: [{ type: "stat", label: "Aceptado", value: "9" }, { type: "stat", label: "Descartado", value: "2" }, { type: "stat", label: "Deshecho", value: "0" }] },
        { type: "row", title: "Deshacer es lo que más cuenta", text: "Nunca pide una valoración", icon: "undo" },
      ],
    },
    adaptsCheck: {
      type: "card",
      children: [
        { type: "callout", title: "¿Dejar que las skills actúen solas?", text: "Aceptaste 9 de las últimas 10." },
        { type: "group", layout: "row", children: [{ type: "button", label: "Sí, avísame después", to: 0 }, { type: "button", label: "Seguir preguntando", kind: "soft", to: 0 }] },
      ],
    },
    where: {
      type: "card",
      children: [
        { type: "choice", label: "Resumir mis notas", options: ["Móvil", "Mi PC", "Nube"], selected: 1 },
        { type: "choice", label: "Comparar dos precios", options: ["Móvil", "Mi PC", "Nube"], selected: 2 },
        { type: "row", title: "El router elige según", text: "Privacidad, batería, conexión y coste", icon: "git-branch" },
      ],
    },
    settings: {
      type: "card",
      children: [
        { type: "choice", label: "Todo", options: ["Estable", "Se adapta"], selected: 1 },
        { type: "row", title: "Inicio", text: "Tarjetas limpias", meta: "se adapta" },
        { type: "row", title: "Las skills actúan solas", text: "Preguntar antes", meta: "sugiere" },
        { type: "row", title: "Avisos de fin de semana", text: "Apagado", meta: "fijo" },
        { type: "row", title: "Dónde corren los modelos", text: "Mi PC", meta: "fijo" },
        { type: "choice", label: "Perfil", options: ["Privado", "Equilibrado", "Abierto"], selected: 1 },
      ],
    },
    skill: {
      type: "card",
      children: [
        { type: "row", title: "Resumen semanal", text: "Los viernes, 17:00", meta: "actúa y avisa", icon: "notebook-text" },
        { type: "row", title: "Resumen matinal", text: "De lunes a viernes, 7:30", meta: "actúa y avisa", icon: "sun" },
        { type: "row", title: "Ordenar recibos", text: "Al llegar uno", meta: "pregunta antes", icon: "file-text" },
      ],
    },
    team: {
      type: "card",
      children: [
        {
          type: "chat",
          messages: [
            { from: "other", agent: true, name: "Quizzer", text: "Fallaste 4 de joins. Necesito dos horas contigo." },
            { from: "other", agent: true, name: "Planner", text: "El jueves a las 17:00 hay hueco. Lo bloqueo." },
          ],
        },
      ],
    },
    miniapp: {
      type: "card",
      children: [
        { type: "stat", label: "Gimnasio, esta semana", value: "4" },
        { type: "bars", values: [1, 0, 1, 0, 1, 1, 0], labels: ["L", "M", "X", "J", "V", "S", "D"], highlight: 5 },
      ],
    },
    connections: {
      type: "card",
      children: [
        { type: "row", title: "Reloj", text: "Sueño", meta: "activado", icon: "watch", tone: "ok" },
        { type: "row", title: "WhatsApp", text: "Ve quién escribe", meta: "apagado", app: "whatsapp" },
        { type: "row", title: "Calendario", text: "Busca huecos", meta: "apagado", app: "calendar" },
      ],
    },
  },
};

export const landing: Record<Lang, LandingCopy> = { en, es };
