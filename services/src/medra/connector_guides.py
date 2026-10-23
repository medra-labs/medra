"""The guides the phone shows inside Medra to set a connector up: one for each service that needs steps, and one for each
kind of setup (connector_setup.SetupKind), for any service without its own. They are settings (connector_guides), so
writing one in medra.toml replaces the default with that id.

A step says what to do, may open a page directly, and may let the person copy one of this server's addresses, such as
the callback URL a service asks for as its redirect URI. `{callback_url}` and `{public_url}` in a step's words are filled
in from this server. Each service's steps were checked in its own documentation (2026-10-22, docs/local/investigacion/
mcp-estado-del-arte.html)."""

from medra.settings import ConnectorGuide, GuideStep


def step(en: str, es: str, link: str | None = None, link_en: str | None = None, link_es: str | None = None, copy: str | None = None) -> GuideStep:
    label = {"en": link_en, "es": link_es} if link_en and link_es else {}
    return GuideStep(text={"en": en, "es": es}, link=link, link_label=label, copy_value=copy)  # type: ignore[arg-type]


def guide(title_en: str, title_es: str, intro_en: str, intro_es: str, steps: list[GuideStep], docs: str | None = None) -> ConnectorGuide:
    return ConnectorGuide(title={"en": title_en, "es": title_es}, intro={"en": intro_en, "es": intro_es}, steps=steps, docs=docs)


def google(service: str, apis: str, docs: str) -> ConnectorGuide:
    """The guide for one of Google's MCP servers: the same OAuth client steps, with that service's APIs to turn on."""
    return guide(
        f"Google {service}: set up the access once",
        f"Google {service}: preparar el acceso una vez",
        f"Google lets Medra reach your {service} only after you set up the access yourself in Google Cloud, Google's site for developers. It takes about ten minutes, once, and the steps below go one by one.",
        f"Google solo deja que Medra llegue a tu {service} si antes preparas tú el acceso en Google Cloud, su web para desarrolladores. Son unos diez minutos, una sola vez, y los pasos de abajo van uno a uno.",
        [
            step(
                "Google's MCP servers are in the Workspace Developer Preview: join it with your Google account first.",
                "Los servidores MCP de Google están en la Workspace Developer Preview: únete primero con tu cuenta de Google.",
                "https://developers.google.com/workspace/preview",
                "Join the preview",
                "Unirte a la preview",
            ),
            step(
                "Create a project in Google Cloud, or pick one you have.",
                "Crea un proyecto en Google Cloud, o elige uno que ya tengas.",
                "https://console.cloud.google.com/projectcreate",
                "Create a project",
                "Crear un proyecto",
            ),
            step(
                f"Turn on the {service} API and its MCP API in that project.",
                f"Activa la API de {service} y su API de MCP en ese proyecto.",
                f"https://console.cloud.google.com/flows/enableapi?apiid={apis}",
                "Turn on the APIs",
                "Activar las APIs",
            ),
            step(
                "In Google Auth Platform, give the app a name, choose External as its audience, and add your own Google account as a test user.",
                "En Google Auth Platform, ponle un nombre a la app, elige External como público y añade tu propia cuenta de Google como usuario de prueba.",
                "https://console.cloud.google.com/auth/audience",
                "Open the audience",
                "Abrir el público",
            ),
            step(
                "In Clients, create a client of type Web application. Under Authorized redirect URIs, paste this address:",
                "En Clientes, crea un cliente de tipo Aplicación web. En URIs de redirección autorizados, pega esta dirección:",
                "https://console.cloud.google.com/auth/clients/create",
                "Create a client",
                "Crear un cliente",
                copy="callback_url",
            ),
            step(
                "Copy the Client ID and the Client secret into the fields below and tap Save and check. Then sign in with the account you added as a test user.",
                "Copia el ID de cliente y el secreto en los campos de abajo y toca Guardar y comprobar. Después inicia sesión con la cuenta que añadiste como usuario de prueba.",
            ),
            step(
                "Google takes a redirect address only on a public domain name, never a bare IP; a Tailscale ts.net name works. While the app is in Testing, the sign-in lasts 7 days and Medra then asks you to sign in again.",
                "Google solo acepta una dirección de redirección con un nombre de dominio público, nunca una IP; un nombre ts.net de Tailscale vale. Mientras la app está en Testing, la sesión dura 7 días y después Medra te pide iniciarla de nuevo.",
            ),
        ],
        docs=docs,
    )


def guides() -> dict[str, ConnectorGuide]:
    return {
        # One per kind of setup, for a service with no guide of its own.
        "sign_in": guide(
            "Sign in",
            "Iniciar sesión",
            "This service lets Medra register by itself, so there is nothing to make or copy. You only sign in.",
            "Este servicio deja que Medra se registre sola, así que no hay nada que crear ni copiar. Solo inicias sesión.",
            [
                step("Tap Sign in. The service's page opens over Medra.", "Toca Iniciar sesión. La página del servicio se abre sobre Medra."),
                step(
                    "Sign in there and allow Medra. The page sends you back here, and the connection shows as connected.",
                    "Inicia sesión allí y permite el acceso a Medra. La página te devuelve aquí y el servidor MCP aparece como conectado.",
                ),
            ],
        ),
        "own_client": guide(
            "Your own OAuth client",
            "Tu propio cliente OAuth",
            "This service only lets in apps that are registered with it. You register Medra once in its developer console, as an OAuth client, and give Medra the client's ID and secret.",
            "Este servicio solo deja entrar a las apps registradas en él. Registras Medra una vez en su consola de desarrollo, como cliente OAuth, y le das a Medra el ID y el secreto del cliente.",
            [
                step(
                    "Open the service's developer console and create an OAuth client of type web application. The service's own guide, below, says where.",
                    "Abre la consola de desarrollo del servicio y crea un cliente OAuth de tipo aplicación web. La guía del propio servicio, abajo, dice dónde.",
                ),
                step(
                    "When it asks for a redirect URI (or callback URL), paste this address:",
                    "Cuando te pida una URI de redirección (o URL de callback), pega esta dirección:",
                    copy="callback_url",
                ),
                step("Copy the client ID and the client secret it shows into the fields below.", "Copia el ID de cliente y el secreto que te muestra en los campos de abajo."),
                step(
                    "Tap Save and check. Medra asks the service whether it knows the client, and then you sign in.",
                    "Toca Guardar y comprobar. Medra pregunta al servicio si conoce el cliente y después inicias sesión.",
                ),
            ],
        ),
        "token": guide(
            "A token or API key",
            "Un token o clave de API",
            "This service takes a key or token that you make in your account. Medra sends it with each request as Authorization: Bearer, and keeps it encrypted on your server.",
            "Este servicio acepta una clave o un token que creas en tu cuenta. Medra lo envía en cada petición como Authorization: Bearer y lo guarda cifrado en tu servidor.",
            [
                step(
                    "In the service, open your account's settings and look for API keys, access tokens or developer settings.",
                    "En el servicio, abre los ajustes de tu cuenta y busca claves de API, tokens de acceso o ajustes de desarrollo.",
                ),
                step(
                    "Create one with only the access Medra needs, and copy it. Many services show it only once.",
                    "Crea uno con solo el acceso que Medra necesita y cópialo. Muchos servicios lo muestran una sola vez.",
                ),
                step(
                    "Paste it below and tap Save and check. Medra connects with it and tells you whether the service accepts it.",
                    "Pégalo abajo y toca Guardar y comprobar. Medra se conecta con él y te dice si el servicio lo acepta.",
                ),
            ],
        ),
        "headers": guide(
            "Values in the headers",
            "Valores en las cabeceras",
            "This service wants a value in each request's headers, such as an API key. Medra keeps it encrypted on your server and sends it only to this service.",
            "Este servicio quiere un valor en las cabeceras de cada petición, como una clave de API. Medra lo guarda cifrado en tu servidor y solo lo envía a este servicio.",
            [
                step("Find the key in your account on the service, usually under API or developer settings.", "Busca la clave en tu cuenta del servicio, normalmente en los ajustes de API o de desarrollo."),
                step(
                    "When Medra already knows the header's name, it puts the value there by itself. When it asks for the name, write the one the service's documentation gives (X-API-Key, for example), or leave Authorization.",
                    "Si Medra ya sabe el nombre de la cabecera, pone el valor ahí sola. Si te pide el nombre, escribe el que da la documentación del servicio (por ejemplo X-API-Key) o deja Authorization.",
                ),
                step("Paste the value and tap Save and check. Medra connects with it to see that it works.", "Pega el valor y toca Guardar y comprobar. Medra se conecta con él para ver que funciona."),
            ],
        ),
        "env": guide(
            "Values for a program on your server",
            "Valores para un programa de tu servidor",
            "This connector runs a program on your Medra server, which reads these values when it starts.",
            "Este servidor MCP ejecuta un programa en tu servidor de Medra, que lee estos valores al arrancar.",
            [
                step("Find each value where its field says.", "Busca cada valor donde dice su campo."),
                step(
                    "Paste them below and tap Save and check. They stay encrypted on your server and reach only this program, when it starts.",
                    "Pégalos abajo y toca Guardar y comprobar. Se quedan cifrados en tu servidor y solo llegan a este programa, al arrancar.",
                ),
            ],
        ),
        # One per service that needs steps of its own.
        "google_calendar": google("Calendar", "calendar-json.googleapis.com,calendarmcp.googleapis.com", "https://developers.google.com/workspace/calendar/api/guides/configure-mcp-server"),
        "google_drive": google("Drive", "drive.googleapis.com,drivemcp.googleapis.com", "https://developers.google.com/workspace/drive/api/guides/configure-mcp-server"),
        "gmail": google("Gmail", "gmail.googleapis.com,gmailmcp.googleapis.com", "https://developers.google.com/workspace/guides/configure-mcp-servers"),
        "github.token": guide(
            "GitHub: a personal access token",
            "GitHub: un token de acceso personal",
            "GitHub's MCP server takes a personal access token. Its scopes say what your agents may reach.",
            "El servidor MCP de GitHub acepta un token de acceso personal. Sus permisos (scopes) dicen a qué llegan tus agentes.",
            [
                step(
                    "Open GitHub's page for tokens. The link starts a classic token with the scopes below already ticked.",
                    "Abre la página de tokens de GitHub. El enlace empieza un token clásico con los permisos de abajo ya marcados.",
                    "https://github.com/settings/tokens/new?scopes=repo,read:org&description=Medra",
                    "New token",
                    "Nuevo token",
                ),
                step(
                    "Keep the scopes repo (your repositories, issues and pull requests, private ones too) and read:org (your organizations). Add others only for what you want Medra to do. Pick an expiry.",
                    "Deja los permisos repo (tus repositorios, issues y pull requests, también los privados) y read:org (tus organizaciones). Añade otros solo para lo que quieras que haga Medra. Elige una caducidad.",
                ),
                step(
                    "Generate it, copy it, paste it below and tap Save and check. A fine-grained token works too, from the same page.",
                    "Genéralo, cópialo, pégalo abajo y toca Guardar y comprobar. Un token de grano fino también sirve, desde la misma página.",
                ),
            ],
            docs="https://github.com/github/github-mcp-server",
        ),
        "github.own_client": guide(
            "GitHub: your own OAuth app",
            "GitHub: tu propia OAuth app",
            "To sign in with GitHub instead of a token, register Medra as an OAuth app in your GitHub account.",
            "Para iniciar sesión con GitHub en vez de usar un token, registra Medra como OAuth app en tu cuenta de GitHub.",
            [
                step(
                    "Open Developer settings, OAuth Apps, New OAuth App.",
                    "Abre Developer settings, OAuth Apps, New OAuth App.",
                    "https://github.com/settings/applications/new",
                    "New OAuth App",
                    "Nueva OAuth App",
                ),
                step("As Homepage URL write your server's address, {public_url}. As Authorization callback URL paste:", "Como Homepage URL escribe la dirección de tu servidor, {public_url}. Como Authorization callback URL pega:", copy="callback_url"),
                step(
                    "Register it, then tap Generate a new client secret. Copy the Client ID and the secret into the fields below and tap Save and check.",
                    "Regístrala y toca Generate a new client secret. Copia el Client ID y el secreto en los campos de abajo y toca Guardar y comprobar.",
                ),
            ],
            docs="https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/creating-an-oauth-app",
        ),
        "home_assistant.token": guide(
            "Home Assistant: a long-lived token",
            "Home Assistant: un token de larga duración",
            "Home Assistant has its own MCP server, the Model Context Protocol Server integration. Medra reaches it with a long-lived access token from your profile.",
            "Home Assistant tiene su propio servidor MCP, la integración Model Context Protocol Server. Medra entra con un token de acceso de larga duración de tu perfil.",
            [
                step(
                    "Add the Model Context Protocol Server integration.",
                    "Añade la integración Model Context Protocol Server.",
                    "https://my.home-assistant.io/redirect/config_flow_start/?domain=mcp_server",
                    "Add the integration",
                    "Añadir la integración",
                ),
                step(
                    "Choose what Medra may see and control: only the entities exposed to voice assistants reach it.",
                    "Elige qué puede ver y manejar Medra: solo le llegan las entidades expuestas a los asistentes de voz.",
                    "https://my.home-assistant.io/redirect/voice_assistants/",
                    "Open Expose",
                    "Abrir Exponer",
                ),
                step(
                    "In your profile, Security, create a long-lived access token at the bottom of the page and copy it. Home Assistant shows it only once.",
                    "En tu perfil, Seguridad, crea un token de acceso de larga duración al final de la página y cópialo. Home Assistant lo muestra una sola vez.",
                    "https://my.home-assistant.io/redirect/profile_security/",
                    "Open Security",
                    "Abrir Seguridad",
                ),
                step(
                    "Write the address where your Medra server reaches Home Assistant, ending in /api/mcp, paste the token, and tap Save and check.",
                    "Escribe la dirección donde tu servidor de Medra llega a Home Assistant, terminada en /api/mcp, pega el token y toca Guardar y comprobar.",
                ),
            ],
            docs="https://www.home-assistant.io/integrations/mcp_server/",
        ),
        "notion": guide(
            "Notion: sign in",
            "Notion: iniciar sesión",
            "Notion's MCP server registers Medra by itself. You sign in and choose what it may see.",
            "El servidor MCP de Notion registra Medra por sí solo. Inicias sesión y eliges qué puede ver.",
            [
                step("Tap Sign in. Notion opens over Medra.", "Toca Iniciar sesión. Notion se abre sobre Medra."),
                step(
                    "Pick the workspace, review what Medra may do, and allow it. Notion sends you back here.",
                    "Elige el espacio de trabajo, revisa lo que Medra puede hacer y permítelo. Notion te devuelve aquí.",
                ),
            ],
            docs="https://developers.notion.com/docs/get-started-with-mcp",
        ),
        "slack": guide(
            "Slack: your own Slack app",
            "Slack: tu propia app de Slack",
            "Slack's MCP server lets in Slack apps that you create for your workspace. You make one, give it Medra's callback URL, and give Medra its client ID and secret.",
            "El servidor MCP de Slack deja entrar a las apps de Slack que creas para tu espacio de trabajo. Creas una, le das la URL de callback de Medra y le das a Medra su ID de cliente y su secreto.",
            [
                step(
                    "Create a Slack app from scratch, in the workspace Medra will use.",
                    "Crea una app de Slack desde cero, en el espacio de trabajo que usará Medra.",
                    "https://api.slack.com/apps?new_app=1",
                    "Create an app",
                    "Crear una app",
                ),
                step(
                    "In OAuth & Permissions, add a redirect URL and paste this address:",
                    "En OAuth & Permissions, añade una Redirect URL y pega esta dirección:",
                    copy="callback_url",
                ),
                step(
                    "On the same page, under User Token Scopes, add the scopes Slack's MCP guide lists for what Medra may do, such as search:read to search.",
                    "En la misma página, en User Token Scopes, añade los permisos que la guía MCP de Slack indica para lo que Medra puede hacer, como search:read para buscar.",
                    "https://docs.slack.dev/ai/mcp-server/",
                    "Slack's MCP guide",
                    "Guía MCP de Slack",
                ),
                step(
                    "In Basic Information, copy the Client ID and the Client Secret into the fields below, and tap Save and check. Then sign in with your Slack account.",
                    "En Basic Information, copia el Client ID y el Client Secret en los campos de abajo y toca Guardar y comprobar. Después inicia sesión con tu cuenta de Slack.",
                ),
            ],
            docs="https://docs.slack.dev/ai/mcp-server",
        ),
    }
