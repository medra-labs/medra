# The Medra backend as one small container. Built from the repository root (see deploy.sh), so the library's generated
# prompt sits next to services/ as it does in the checkout: settings.ROOT is two levels above the package.
FROM python:3.12-slim
COPY --from=ghcr.io/astral-sh/uv:0.8 /uv /usr/local/bin/uv
# Node runs the library's reader, which checks every screen before it goes out (packages/library/generated/check).
COPY --from=node:22-slim /usr/local/bin/node /usr/local/bin/node
# npx starts connectors whose MCP server is an npm package, such as Google Calendar (docs/SELF-HOSTING.md, "Connectors").
COPY --from=node:22-slim /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/npm
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm && ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx
# The app maker looks at what it made with a headless browser (services/src/medra/maker/render.py): the distribution's
# Chromium and one small font family with the accents an app's text uses. The container is the browser's sandbox
# (Chromium's own needs user namespaces Docker does not give), and renders reach no network unless the settings allow it.
RUN apt-get update \
 && apt-get install -y --no-install-recommends chromium fonts-dejavu-core \
 && rm -rf /var/lib/apt/lists/* \
 && printf '#!/bin/sh\nexec /usr/bin/chromium --no-sandbox --disable-dev-shm-usage "$@"\n' > /usr/local/bin/medra-chromium \
 && chmod +x /usr/local/bin/medra-chromium
WORKDIR /app
COPY services/pyproject.toml services/uv.lock services/README.md services/
COPY services/src services/src
# Optional extras, as a space-separated list: `search` adds search by meaning (fastembed and onnxruntime, about 100 MB
# more in the image; the model itself is downloaded on first use into data/models). Empty, notes are searched as written.
ARG EXTRAS=""
RUN cd services && uv sync --frozen --no-dev $(for extra in $EXTRAS; do printf -- '--extra %s ' "$extra"; done)
COPY services/agents services/agents
COPY services/apps services/apps
COPY services/skills services/skills
COPY packages/library/generated packages/library/generated
# The real sandbox shell a free-form part runs in, which the app maker renders parts with.
COPY packages/contract/sandbox packages/contract/sandbox
ENV PATH="/app/services/.venv/bin:$PATH"
EXPOSE 8000
CMD ["uvicorn", "medra.server:create_app", "--factory", "--host", "0.0.0.0", "--port", "8000"]
