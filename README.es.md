<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="104">
  </picture>
</p>

<h1 align="center">Medra</h1>

<p align="center">
  <strong>¿Cómo funcionaría un sistema operativo si las personas y la IA estuvieran hechas para convivir?</strong>
</p>

<p align="center">
  Una pregunta abierta, explorada construyéndola.
</p>

<p align="center">
  <a href="docs/VISION.md"><img src="https://img.shields.io/badge/Docs-Read-7c5cf0?style=flat-square&logo=readthedocs&logoColor=white" alt="Documentación de Medra"></a>
</p>

<p align="center">
  <a href="README.md">English</a>
</p>

## ¿Qué es Medra?

Medra explora una pregunta: ¿cómo es un sistema operativo cuando las personas y la IA están hechas para convivir? Las apps que ya usas se quedan donde están. A su alrededor, agentes con memoria propia te ayudan con lo que estás haciendo: te avisan de que lloverá a las cinco, te buscan una hora para empezar el proyecto que dejaste abierto o te tienen lista una tarea cuando vuelves. Tú decides cuánto hace cada uno por su cuenta, desde solo sugerir hasta actuar.

Está diseñado desde abajo como sistema operativo. El primer paso es un launcher en Android, y las ideas no dependen de una sola plataforma.

Pensado para todo el mundo. Todo en él se puede configurar.

El nombre viene de la palabra gallega *medrar*, crecer. Una persona y sus agentes mejoran juntos.

## Cómo funciona

| Pieza | Qué hace |
|---|---|
| Modelos | Un router y modelos específicos, uno para cada tarea |
| Memoria | Notas en Markdown. Editar una nota cambia la respuesta, sin reentrenar |
| Interfaz | Gen UI construida con un conjunto fijo de piezas |
| Apps | Se quedan. Los agentes trabajan a su lado |
| Aspecto | Un aspecto por defecto que cualquiera puede cambiar con tokens |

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
- [lora-kernel](https://github.com/EvolvingAgentsLabs/lora-kernel) es un proyecto ajeno cuyo enfoque de memoria y herramientas sigue Medra.

## Licencia

Todavía no hay licencia. El repositorio es privado.
