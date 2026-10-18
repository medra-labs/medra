import pytest

from medra.settings import Settings


@pytest.fixture(autouse=True)
def agents_in_a_temporary_folder(tmp_path, monkeypatch):
    """A test that talks to an agent with the default settings must not leave its last words in the real data folder."""
    monkeypatch.setattr(Settings.model_fields["agents_dir"], "default", tmp_path / "default-agents")
    monkeypatch.setattr(Settings.model_fields["apps_dir"], "default", tmp_path / "default-apps")
    monkeypatch.setattr(Settings.model_fields["notes_dir"], "default", tmp_path / "default-notes")
    Settings.model_rebuild(force=True)
