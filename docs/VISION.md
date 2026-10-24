# Vision

## What it is

Medra is the exploration of how we should relate to technology. AI is already part of the day, and its potential to change the world is visible, so the question is what an operating system would look like under this new paradigm. People and agents, and how they interact, come in as the part to explore. The app, and the system if it comes to that, are ways of doing the exploration, not its definition. It follows one belief: technology should make people's lives better.

A normal phone with a living layer on top. It starts on Android, and the ideas do not depend on one platform. The apps keep working as they do today. Above them, agents with memory do things for you and decide what to put in front of you at each moment. The AI is part of the system, and chat is one way in.

## The weekend

Chris Dixon wrote that what the smartest people do on the weekends is what everyone else will do during the week in ten years. Using agents the way a few people do today, with memory, tools and routines that work on their own, is that weekend. Most people have this technology in their phone and don't get much out of it yet, because it takes knowing how to set it up.

## Why

- Use the phone less for feeds and short video without giving up what makes it useful. The first plan was a used Pixel with those apps left out.
- Find out what it is like to live with agents day to day.
- It is a project I enjoy and want to build. Being useful for a portfolio is a side effect.

## What Medra bets on

A draft list, in Jose's words from 2026-10-24, kept for when the web tells what Medra bets on and why. They are many
things, and they come from the same exploration.

- **Agents on the phone, within everyone's reach.** Agents with memory and tools, without a computer and without
  knowing how to set them up.
- **Making apps from the phone.** Vibecoding on a phone: ask for an app and Medra builds it.
- **Software made for each person.** The apps, the way answers come and what Medra knows about you fit you, not the
  other way round.
- **Each thing for what it does best.** Small classic models where they are enough, an LLM where it adds something.
- **Optional, on your own server.** Every piece can be turned off, and the data lives on the person's server.
- **Useful, not flattering.** Medra learns how you like things said and shown, never what you want to hear.

## Principles

1. Apps stay. For simple, repeated tasks an app is the better interface.
2. Chat with tools and generated interface pieces already works well. It stays.
3. What is new is the system as a proactive surface: an agent chooses what to show based on context.
4. Designed for everyone and built first by and for its author. Everything is configurable, including the look, through tokens. So is how much it adapts: for each setting the person chooses whether it stays fixed, whether the system only suggests changes, or whether it adapts by itself, for everything at once or one setting at a time.
5. One specific model per job. This is a design choice as much as a cost one.
6. The look comes from the elastic-ui design language: parts transform in place, motion explains the change, depth comes from tones, and few boxes.
7. Talking to agents is not only chat. They also reach you through cards, interface pieces that change in place, proactive notices and results of work done in the background. Chat is one of those ways.
8. The more the system knows, the more it can do, and each person chooses what to connect: a messaging app, a watch, the calendar, the location, a school portal. One person connects a lot, another nothing, and it works for both. Each connection can go up, down or off, and what it unlocks is said before it is turned on. How much an agent should know about a life is part of what Medra explores.
9. A model sits behind an interface, and where it runs is configuration. The same call can be answered by a small model on the phone, one on a PC or one from a paid API. The router picks by privacy, battery, connection, cost and quality, and the user can pin any task to one place.

## Three ways of living with agents

1. You ask, the agent acts.
2. The agent proposes: it tells you what it sees.
3. Agents work on their own and the phone shows you the result.

Which one carries the most weight is still open.

## Layers

- **Platform shell:** an Android app first that can also be the home screen. Deeper system changes only if they turn out to be needed.
- **Contract:** the catalogue of interface pieces, the agent protocol and the memory format. It lives apart from any client and is tested against each one.
- **Client:** one native client per platform, Android first in Compose, in the elastic-ui design language. A sandboxed WebView only for free-form artifacts. A web demo with sample data shows the idea to people.
- **Agents and memory:** small specialist models behind a router, with memory kept as Markdown notes.

## The system learns

It can create a skill, an agent, a team of agents, a mini-app from a template, a small model or a small adapter. A team is an idea still to test: a group of specialists for one area of your life, such as a few for studying or one each for backend and frontend when developing. Creation starts in one of two ways: you ask for it, or the system notices something you repeat by hand and offers. For each kind you choose whether it only suggests or acts on its own, which matters most for the second way, since in the first you already asked.

The idea behind it is a phone where you can make your own tools. People already have agents write their apps, and the next step is that the phone does it as part of normal use. An adapter has to pass a check before it turns on, even when set to act. Whatever the system does by itself, it tells you, and lets you undo it when it can be undone. What cannot be undone, such as sending a message, it asks about first.

## Out of scope at the start

Training a base model, touching the Linux kernel, replacing installed apps, and personalization with adapters before it is shown to be needed. Everything is optional and the user sets the limits, including how much an agent may do on its own.
