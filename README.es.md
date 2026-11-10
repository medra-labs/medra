<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="96">
  </picture>

  <h1>Medra</h1>

  <p><strong>¿Cómo funcionaría un sistema operativo si las personas y la IA estuvieran hechas para convivir?</strong></p>

  <p><a href="docs/VISION.md">Documentación</a> · <a href="README.md">English</a></p>
</div>

<img src="assets/readme/hero.png" alt="Cuatro pantallas de la demo web: conversaciones, lluvia, una entrega y conexiones" width="100%">

## ¿Qué es Medra?

Medra es la exploración de cómo deberíamos relacionarnos con la tecnología.

La IA ya forma parte del día, para unos más y para otros menos, y se ve el potencial de los nuevos avances para cambiar el mundo. Visto esto, ¿cómo sería rehacer un sistema operativo bajo este nuevo paradigma?

Medra trabaja bajo esa pregunta, en primera instancia desarrollando un launcher para Android. Reúne agentes de IA, generative UI, personalización y software a medida. Todo ello parte de una creencia: la tecnología debería mejorar la vida de las personas.

El nombre viene de la palabra gallega *medrar*, crecer. Una persona y sus agentes mejoran juntos.

## Dónde estamos

La app de Android es un launcher: un inicio propio, conversaciones con agentes, apps que hacen los agentes, rutinas y notificaciones. Se empareja con un servidor que la persona ejecuta por su cuenta ([docs/SELF-HOSTING.md](docs/SELF-HOSTING.md)), donde viven los agentes, la memoria y lo que Medra aprende. La demo web es un móvil simulado en el navegador que reproduce escenarios guionizados, sin ningún modelo detrás.

Cada pieza más allá de lo básico es opcional: tiene un ajuste, y apagada Medra funciona como antes. `GET /features` las lista. Lo que está hecho:

- **Memoria.** Cada línea de una nota guarda de dónde viene y desde cuándo vale, y se puede invalidar y recuperar. «Lo que sé de ti», en el móvil, muestra en un sitio lo que Medra sabe: hechos, lugares, preferencias, notas y propuestas. Por la noche se resume cada conversación terminada y se proponen cambios a las notas; no se escribe nada hasta que la persona acepta.
- **El día.** Con el permiso de la persona, el móvil envía puntos de ubicación. El servidor encuentra en ellos visitas y sitios habituales (HDBSCAN), les pone nombre con Google Places u OpenStreetMap y pregunta una vez por un sitio del que no está seguro. También divide el día en tramos.
- **Decidir.** Las notas se buscan por sus palabras y por su significado (BM25 y embeddings locales, combinados con RRF). Una notificación del móvil va a los agentes a los que concierne, y la persona puede corregir a quién va.
- **Conocer a la persona.** Lo largas y lo visuales que deben ser las respuestas, y cada cuánto interrumpir, se aprende de lo que hace la persona, en cada contexto. El código lo convierte en un bloque fijo de instrucciones para el modelo. Algunos días Medra responde sin él, para comparar. Una vez al mes, una prueba de complacencia (sycophancy) hace a los agentes las mismas preguntas con y sin lo que leen sobre la persona.
- **Los modelos del propio móvil.** Leer el texto de una foto, leer en voz alta, escuchar con el diálogo del sistema y traducir en el dispositivo, cada uno con el permiso de la persona para cada app y cada agente.

Algunos modelos corren en sombra: anotan lo que decidirían mientras siguen decidiendo las reglas. Son un modelo de cuándo debe despertar un agente, el sueño leído como un pequeño modelo oculto de Markov y un despertador que calcula cada tarde a qué hora despertar al día siguiente.

## El aspecto

El logo es una media luna violeta que sostiene una pequeña elipse clara: dos compañeros suaves, uno grande y otro pequeño, sin ojos. El violeta es el único color de marca y significa que hay un agente presente. Los avatares de los agentes salen de esas mismas dos formas, cada uno con su silueta y un detalle propio.

<img src="assets/readme/companion-walk.webp" alt="Una persona camina por un sendero en un paisaje de acuarela, con una luz lavanda pálida flotando a su lado" width="100%">

La luz compañera es la otra mitad de la identidad: una luz lavanda pálida que camina junto a la persona y la guía, aquí dibujada en acuarela. Las páginas de la marca, de los avatares de los agentes y de las direcciones que se probaron están en [assets/identity](assets/identity/), y las reglas en [docs/DESIGN.md](docs/DESIGN.md) (en inglés). Abre `brand.html` y `agents.html` en un navegador.

<img src="assets/readme/banner.webp" alt="Un degradado violeta y rosa con la pregunta: How should we relate to technology?" width="100%">

## Probarlo

Necesitas Node 22 y pnpm.

```bash
pnpm install
pnpm demo
```

Primero se abre la landing, y la demo queda a un clic.

## Documentación

La visión, el diseño, las decisiones y el resto están en [docs](docs/). Están en inglés.

## Licencia

AGPL-3.0, por ahora. Mira [LICENSE](LICENSE).
