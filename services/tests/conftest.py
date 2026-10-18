import pytest

from medra.settings import Settings


@pytest.fixture(autouse=True)
def agents_in_a_temporary_folder(tmp_path, monkeypatch):
    """A test that talks to an agent with the default settings must not leave its last words in the real data folder."""
    monkeypatch.setattr(Settings.model_fields["agents_dir"], "default", tmp_path / "default-agents")
    Settings.model_rebuild(force=True)
