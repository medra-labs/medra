"""Everything a person or a deployment could want to change, as named settings with a default.

A models entry maps a name an agent uses (`default`, `fast`) to a provider and that provider's model, so no
agent and no code names a vendor's model. Secrets are never stored here: a provider names the variable that
holds its key, read from the environment or from the repository's `.env`.
"""

import os
import tomllib
from pathlib import Path

from dotenv import dotenv_values
from pydantic import BaseModel, ConfigDict, Field

ROOT = Path(__file__).parents[3]


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Provider(Strict):
    """A service that speaks the OpenAI chat format. Another kind of provider gets its own class and a `kind`."""

    kind: str = "openai-compatible"
    base_url: str
    api_key_env: str


class ModelRef(Strict):
    provider: str
    model: str
    temperature: float | None = None


class Settings(Strict):
    providers: dict[str, Provider] = Field(
        default_factory=lambda: {"deepseek": Provider(base_url="https://api.deepseek.com", api_key_env="DEEPSEEK_API_KEY")}
    )
    models: dict[str, ModelRef] = Field(
        default_factory=lambda: {
            "default": ModelRef(provider="deepseek", model="deepseek-flash"),
            "strong": ModelRef(provider="deepseek", model="deepseek-v4-pro"),
        }
    )
    language: str | None = Field(
        default=None,
        description="The language every text is written in. Unset, the model follows the person, and a short or misspelled message does not change it.",
    )
    library_prompt: Path = ROOT / "packages/library/generated/prompt.txt"
    repair_attempts: int = Field(default=2, ge=0, description="How many times the model is asked to correct a screen the reader found faults in.")
    history_turns: int = Field(default=20, ge=1, description="How many earlier turns are sent with a new message.")


def load_settings(path: Path | None = None) -> Settings:
    """Defaults, overridden by a TOML file when there is one (`MEDRA_SETTINGS`, or `medra.toml` in the repository)."""
    file = path or Path(os.environ.get("MEDRA_SETTINGS", ROOT / "medra.toml"))
    return Settings.model_validate(tomllib.loads(file.read_text())) if file.exists() else Settings()


def secret(name: str) -> str | None:
    return os.environ.get(name) or dotenv_values(ROOT / ".env").get(name) or None
