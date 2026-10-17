"""Writes the manifest's JSON Schema, so a client can list agents with the same shape."""

import json
from pathlib import Path

from medra.harness.manifest import AgentManifest

OUT = Path(__file__).parents[3] / "schema" / "agent.schema.json"

if __name__ == "__main__":
    OUT.write_text(json.dumps(AgentManifest.model_json_schema(), indent=2) + "\n")
    print("wrote", OUT)
