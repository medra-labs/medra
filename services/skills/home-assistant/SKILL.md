---
name: home-assistant
description: Reading and changing the person's Home Assistant (lights, switches, scripts, scenes, the TV) with net_fetch and net_send, and writing a routine's steps that call a service and check it happened. Read it before touching their home or writing steps for it.
---

# Home Assistant over its REST API

The person connected their Home Assistant to Medra with an address and a long-lived token. You never see the token:
the server adds it to every request to that address. You use two tools and nothing else:

- `net_fetch` reads (`GET`). Granted per host and port: `network:<host>:<port>` (just `network:<host>` for https on 443).
- `net_send` changes (`POST` with a JSON body). Granted apart: `network:<host>:<port>:write`.

Talking about the home in a conversation can also go through the Home Assistant connector, if the person added it. A
routine's steps always use the REST API below: it answers the same way every time, and every change can be checked.

## Where it is

The person's own hosts, as they are now:

{own_hosts}

Home Assistant is the one called `home_assistant` (unless the person named it otherwise). Use its address exactly,
scheme, host and port included, written `<base>` below. If it is not there, it is not connected: say so and point the
person to Connections on their phone. Do not guess an address and do not ask for the token.

Only the paths listed for it are reached. Anything else is refused before it leaves the server, on purpose: the
services that run commands, add-ons or change Home Assistant itself (`shell_command`, `hassio`, `homeassistant`...) are
never among them, and neither is `/api/config`.

## Reading a state

`GET <base>/api/states/<entity_id>` gives one entity:

```json
{"entity_id": "light.luz_dormitorio", "state": "on",
 "attributes": {"friendly_name": "Luz del dormitorio", "brightness": 180, "color_temp_kelvin": 2700},
 "last_changed": "2026-10-24T05:30:12+00:00"}
```

- `state` is always text: `"on"`, `"off"`, `"unavailable"`, `"unknown"`, `"21.5"`, `"playing"`.
- Brightness is `attributes.brightness`, 0 to 255, only while the light is on.
- `GET <base>/api/states` gives every entity. It is long; read one entity when you know which. The person picks devices
  by name on the phone, so you usually get the entity id from them or from the routine.

## Calling a service

`POST <base>/api/services/<domain>/<service>` with the entity and the service's fields:

| To | Path | Body |
|---|---|---|
| Turn a light on, dimmed, slowly | `/api/services/light/turn_on` | `{"entity_id": "light.x", "brightness_pct": 40, "transition": 600}` |
| Turn something off | `/api/services/switch/turn_off` | `{"entity_id": "switch.x"}` |
| Start a script without waiting for it | `/api/services/script/turn_on` | `{"entity_id": "script.x", "variables": {"minutes": 30}}` |
| Run a scene | `/api/services/scene/turn_on` | `{"entity_id": "scene.x"}` |
| Pause the TV | `/api/services/media_player/media_pause` | `{"entity_id": "media_player.x"}` |

The answer is a list of the states that changed, often empty. **A 200 does not mean the device changed**: Home
Assistant answers before a slow light or a TV reacts, and a device that is off the network still gets a 200. Whatever
matters is checked by reading its state afterwards.

`script.turn_on` returns at once and the script runs on its own; calling `script.<name>` directly waits until it ends,
which a long sunrise would turn into a timeout. Prefer `script.turn_on`.

## In a routine's steps

A step never holds a token or an address it made up: it names `<base>` from the list above, and the connection adds
the token. Every `call` that matters has a `check` after it. Before saving, the routine's agent needs both grants for
the host set to Always (`network:<host>:<port>` and `network:<host>:<port>:write`); at 7:00 nobody is there to say yes.

- `call` with `net_send`: `{"url": ..., "method": "POST", "body": {...}}`. Mark it `idempotent` when sending it twice
  does no harm (turning on is; toggling is not).
- `check` with `net_fetch`: `{"url": "<base>/api/states/<entity_id>"}`, a JSON pointer into the answer (`/state`,
  `/attributes/brightness`), `eq`, `in`, `gte` or `lte`, and a value. `"21.5"` equals `21.5`. Use `in` for
  several good states (`["on", "playing"]`). Give it `every_s` and a `timeout_s` long enough for the device.
- `wait` for what takes time on purpose (a 30 minute sunrise), then check again.

### Worked example: a sunrise and a light check

The script `script.amanecer_dormitorio` raises `light.luz_dormitorio` over 30 minutes. If the light is not on after a
couple of minutes, the fallback turns it on fully. Here `<base>` is `http://homeassistant.local:8123`.

```json
{
  "steps": [
    {"kind": "call", "tool": "net_send", "idempotent": true, "retries": 2, "backoff_s": 10,
     "args": {"url": "http://homeassistant.local:8123/api/services/script/turn_on", "method": "POST",
              "body": {"entity_id": "script.amanecer_dormitorio", "variables": {"minutes": 30}}}},
    {"kind": "check", "tool": "net_fetch", "pointer": "/state", "op": "eq", "value": "on",
     "every_s": 10, "timeout_s": 180, "on_fail": "fallback",
     "args": {"url": "http://homeassistant.local:8123/api/states/light.luz_dormitorio"}},
    {"kind": "wait", "seconds": 1800},
    {"kind": "check", "tool": "net_fetch", "pointer": "/attributes/brightness", "op": "gte", "value": 200,
     "every_s": 30, "timeout_s": 300, "on_fail": "continue",
     "args": {"url": "http://homeassistant.local:8123/api/states/light.luz_dormitorio"}}
  ],
  "fallback": [
    {"kind": "call", "tool": "net_send", "idempotent": true, "retries": 1, "on_fail": "continue",
     "args": {"url": "http://homeassistant.local:8123/api/services/light/turn_on", "method": "POST",
              "body": {"entity_id": "light.luz_dormitorio", "brightness_pct": 100}}}
  ]
}
```

Why it is shaped this way: the script starts the sunrise without blocking the run; the first check catches a script
that did not start or a light that is off the network, early enough for the fallback to still wake the person; the
last check only notes a dim end (`continue`), since the person is already awake by then.

## When something fails

- "is not among the paths": that domain is not one the connection may call. Do not try another path; tell the person
  which service you wanted, since they choose the domains in the settings.
- "The source answered 401": the token was revoked or expired. The person gives a new one in Connections.
- `"unavailable"` as a state: the device is off the network. Calling it again will not help.
