<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="104">
  </picture>
</p>

<h1 align="center">Medra</h1>

<p align="center">
  <strong>Medra es una capa operativa nativa de agentes para móviles, donde modelos específicos, Gen UI y memoria trabajan junto a las apps que ya usas.</strong>
</p>

<p align="center">
  Pensado para todo el mundo. Todo en él se puede configurar.
</p>

<p align="center">
  <a href="docs/VISION.md"><img src="https://img.shields.io/badge/Docs-Read-7c5cf0?style=flat-square&logo=readthedocs&logoColor=white" alt="Documentación de Medra"></a>
</p>

<p align="center">
  <a href="README.md">English</a>
</p>

## ¿Qué es Medra?

La mayoría de los móviles te piden que aprendas cada app y que la abras tú. Los asistentes de IA suelen llegar como una ventana de chat encima, y el móvil sigue igual. Medra parte del otro lado. Las apps se quedan donde están. Por encima, una capa de agentes pequeños con memoria decide qué ponerte delante: un aviso de que lloverá a las cinco, un bloque de tiempo para empezar con el proyecto que dejaste abierto, el resultado de una tarea que un agente terminó mientras no estabas. El chat es una forma de entrar. Tú eliges cuánto hace cada agente por su cuenta, desde solo sugerir hasta actuar.

Empieza en Android. Las ideas no dependen de una sola plataforma, así que otras pueden venir después.

El nombre viene de la palabra gallega *medrar*, crecer. Una persona y sus agentes mejoran juntos.

## Cómo funciona

| En vez de | Medra hace |
|---|---|
| Un modelo grande para todo | Un router y modelos específicos, uno para cada tarea |
| Memoria encerrada en un modelo | Notas en Markdown. Editar una nota cambia la respuesta, sin reentrenar |
| Reglas escritas en un prompt | Reglas fijas que deciden qué datos pueden pasar entre agentes |
| Apps sustituidas por un chat | Las apps se quedan. Los agentes añaden una capa encima |
| Pantallas dibujadas de antemano | Gen UI construida con un conjunto fijo de piezas |
| Un mismo aspecto para todos | Un aspecto por defecto que cualquiera puede cambiar con tokens |

Los modelos específicos pueden ser adaptadores LoRA pequeños sobre un modelo base compartido. Cubren muchas tareas: enrutar, clasificar, vigilar señales, recuperar memoria, gestionar mensajes y calendario, y escribir interfaces. Un modelo pequeño siempre activo puede despertar a los más grandes solo cuando hace falta.

## Estado

> **Estado: fase de idea.** Nada de esto funciona todavía. Lo que existe es la estructura del repositorio, las notas de diseño y una maqueta interactiva que se abre en el navegador: [`docs/mockups/index.html`](docs/mockups/index.html).

## Estructura del repositorio

| Ruta | Para qué sirve |
| --- | --- |
| `apps/android` | Launcher y capa de sistema (Kotlin, Gradle). Vacío por ahora. |
| `apps/web` | El cliente que muestra el launcher. Vacío por ahora. |
| `packages` | Paquetes TypeScript compartidos. Vacío por ahora. |
| `services` | Backend de agentes. El lenguaje sigue abierto. Vacío por ahora. |
| `docs` | Visión, diseño, decisiones, notas de investigación y referencias. |

JavaScript y TypeScript usan pnpm workspaces. La app de Android se compila con Gradle por separado.

## Documentación

Los documentos están en inglés.

- [Vision](docs/VISION.md): qué es Medra, por qué existe y qué deja fuera.
- [Design language](docs/DESIGN.md): el aspecto y las reglas de movimiento.
- [Decisions](docs/DECISIONS.md): lo decidido y lo que sigue abierto.
- [Roadmap](ROADMAP.md): los pasos, en orden.
- [Research notes](docs/RESEARCH.md): la primera sesión de ideas.
- [References](docs/REFERENCES.md): proyectos y fuentes en los que se apoya la idea.

## Ecosistema

Medra es independiente de estos proyectos y todavía no depende de ellos.

- [elastic-ui](https://github.com/JoseEstevez520/elastic-ui) es el lenguaje de diseño detrás del aspecto por defecto.
- [DBP](https://github.com/JoseEstevez520/DBP) es el protocolo de fronteras de datos en el que se apoya la idea.
- [lora-kernel](https://github.com/EvolvingAgentsLabs/lora-kernel) es un proyecto ajeno cuyo enfoque de memoria y herramientas sigue Medra.

## Licencia

Todavía no hay licencia. El repositorio es privado.
