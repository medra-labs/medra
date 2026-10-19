# The Medra backend as one small container. Built from the repository root (see deploy.sh), so the library's generated
# prompt sits next to services/ as it does in the checkout: settings.ROOT is two levels above the package.
FROM python:3.12-slim
COPY --from=ghcr.io/astral-sh/uv:0.8 /uv /usr/local/bin/uv
# Node runs the library's reader, which checks every screen before it goes out (packages/library/generated/check).
COPY --from=node:22-slim /usr/local/bin/node /usr/local/bin/node
WORKDIR /app
COPY services/pyproject.toml services/uv.lock services/README.md services/
COPY services/src services/src
RUN cd services && uv sync --frozen --no-dev
COPY services/agents services/agents
COPY services/apps services/apps
COPY packages/library/generated packages/library/generated
ENV PATH="/app/services/.venv/bin:$PATH"
EXPOSE 8000
CMD ["uvicorn", "medra.server:create_app", "--factory", "--host", "0.0.0.0", "--port", "8000"]
