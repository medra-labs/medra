<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="104">
  </picture>
</p>

<h1>Medra</h1>

<p>
  <strong>¿Cómo funcionaría un sistema operativo si las personas y la IA estuvieran hechas para convivir?</strong>
</p>

<p>
  Una pregunta abierta, explorada construyéndola.
</p>

<p>
  <a href="docs/VISION.md"><img src="https://img.shields.io/badge/Docs-Read-7c5cf0?style=flat-square&logo=readthedocs&logoColor=white" alt="Documentación de Medra"></a>
</p>

<p>
  <a href="#ejecutarlo-en-local">Ejecutar en local</a> ·
  <a href="README.md">English</a>
</p>

## ¿Qué es Medra?

Medra es la exploración de cómo deberíamos relacionarnos con la tecnología.

La IA ya forma parte del día, para unos más y para otros menos, y se ve el potencial de los nuevos avances para cambiar el mundo. Visto esto, ¿cómo sería rehacer un sistema operativo bajo este nuevo paradigma?

Medra trabaja bajo esa pregunta, en primera instancia desarrollando un launcher para Android. Reúne agentes de IA, generative UI, personalización y software a medida. Todo ello parte de una creencia: la tecnología debería mejorar la vida de las personas.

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

Cuando el sistema nota algo que repites a mano, puede sugerir una skill, un agente, una mini-app o un adaptador pequeño, o crearlo él mismo si lo permites. La persona pone los límites para cada tipo de cosa, y el sistema los respeta.

## Qué puedes hacer hoy

- **Probar la demo web.** Un móvil simulado reproduce momentos guionizados de un día: lluvia de camino a casa, una entrega que nadie mencionó, contratar un agente para una época cargada, un hábito que se convierte en skill y más. El botón Show los reproduce todos seguidos.
- **Explorar las maquetas** en el navegador: cinco escenas interactivas que muestran cómo podrían verse y moverse el inicio, el chat, los resultados en segundo plano, los modelos especialistas y la memoria.
- **Leer el diseño** en `docs/`: la visión, el lenguaje de diseño, las decisiones, las notas de investigación y el roadmap.

> **Estado.** La demo web funciona: un móvil simulado en el navegador que reproduce escenarios guionizados. No hay ningún modelo detrás. La app de Android y el backend siguen vacíos.

## Verlo

### Las maquetas

Cinco escenas con el aspecto de [elastic-ui](https://github.com/JoseEstevez520/elastic-ui). Un inicio vivo con un chat que crece desde su barra. Los resultados de agentes que trabajaron en segundo plano. Una petición que pasa por varios modelos específicos. Una memoria que sigue una nota editada. Y el sistema creando skills, agentes, apps y adaptadores, con la opción de sugerir o actuar para cada uno. Todo son datos de ejemplo.

## Ejecutarlo en local

La demo web necesita Node 22 y pnpm:

```bash
pnpm install
pnpm demo
```

Las maquetas no necesitan instalar nada. Abre el archivo en cualquier navegador:

```bash
xdg-open docs/mockups/index.html
```

En macOS, usa `open` en lugar de `xdg-open`.

## Estructura del repositorio

| Ruta | Para qué sirve |
| --- | --- |
| `apps/android` | La app de Android y su modo pantalla de inicio (Kotlin, Compose, Gradle). Vacío por ahora. |
| `apps/web` | La demo web: un móvil simulado en el navegador, con escenarios guionizados. |
| `packages/contract` | El catálogo de piezas de interfaz y los escenarios que lo ejercitan, con su JSON Schema. |
| `services` | Backend de agentes (Python). Vacío por ahora. |
| `docs` | Visión, diseño, decisiones, notas de investigación, referencias y las maquetas. |

JavaScript y TypeScript usan pnpm workspaces. La app de Android se compila con Gradle por separado.

## Documentación

Los documentos están en inglés.

- [Vision](docs/VISION.md): qué es Medra, por qué existe y qué deja fuera.
- [Design language](docs/DESIGN.md): el aspecto y las reglas de movimiento.
- [Voice](docs/VOICE.md): cómo escribe Medra sobre sí mismo.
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
