import pytest

from medra.settings import Adapting, AlarmClock, Backup, Form, Gate, Home, Learning, McpServing, Morning, Offers, PhoneActions, PlaceSettings, Settings, Sycophancy


@pytest.fixture(autouse=True)
def agents_in_a_temporary_folder(tmp_path, monkeypatch):
    """A test that talks to an agent with the default settings must not leave its last words in the real data folder."""
    monkeypatch.setattr(Settings.model_fields["agents_dir"], "default", tmp_path / "default-agents")
    monkeypatch.setattr(Settings.model_fields["apps_dir"], "default", tmp_path / "default-apps")
    monkeypatch.setattr(Settings.model_fields["notes_dir"], "default", tmp_path / "default-notes")
    monkeypatch.setattr(Settings.model_fields["app_maker_dir"], "default", tmp_path / "default-maker")
    monkeypatch.setattr(Settings.model_fields["devices_file"], "default", tmp_path / "devices.json")
    monkeypatch.setattr(Settings.model_fields["wake_dir"], "default", tmp_path / "wakes")
    monkeypatch.setattr(Settings.model_fields["notify_dir"], "default", tmp_path / "notifications")
    monkeypatch.setattr(Settings.model_fields["conversations_dir"], "default", tmp_path / "conversations")
    monkeypatch.setattr(Settings.model_fields["pairing_file"], "default", tmp_path / "pairing.json")
    # The working copies of a coding agent through MCP (medra/mcp_server.py).
    monkeypatch.setattr(McpServing.model_fields["copies_dir"], "default", tmp_path / "mcp-copies")
    monkeypatch.setattr(Settings.model_fields["model_choices_file"], "default", tmp_path / "models.json")
    monkeypatch.setattr(Settings.model_fields["profile_file"], "default", tmp_path / "profile.json")
    monkeypatch.setattr(Settings.model_fields["settings_overrides_file"], "default", tmp_path / "settings.json")
    # The network rule resolves every name on each call; tests never ask DNS, so every name is one address on the internet.
    import medra.net_rule

    async def resolved(host, port):
        return ["93.184.215.14"]

    monkeypatch.setattr(medra.net_rule, "resolve", resolved)
    # The catalog's search reads the MCP registry over the internet; its tests give it a stand-in.
    monkeypatch.setattr(Settings.model_fields["connector_registry_url"], "default", "")
    # Most tests talk to an open development server; the pairing tests turn the requirement back on.
    monkeypatch.setattr(Settings.model_fields["auth_required"], "default", False)
    # The titler would ask the tests' scripted providers for a title and take their answers; the title tests turn it on.
    monkeypatch.setattr(Settings.model_fields["title_enabled"], "default", False)
    # The morning summary would turn today's day card into itself and depend on the hour a test runs at; its tests turn it on.
    monkeypatch.setattr(Morning.model_fields["on"], "default", False)
    monkeypatch.setattr(Morning.model_fields["dir"], "default", tmp_path / "morning")
    # Moving the summary into Tu día would turn every summary test's into a routine; its tests turn it on.
    monkeypatch.setattr(Morning.model_fields["move_to_day"], "default", False)
    monkeypatch.setattr(Settings.model_fields["proactive_dir"], "default", tmp_path / "proactive")
    # What the system changes of its own pieces, and the skills it writes, never land in the real data folder.
    monkeypatch.setattr(Adapting.model_fields["dir"], "default", tmp_path / "adapting")
    monkeypatch.setattr(Adapting.model_fields["skills_dir"], "default", tmp_path / "own-skills")
    # What the phone sends and what is learned from it, and the offers said no to, never land in the real data folder.
    monkeypatch.setattr(Learning.model_fields["dir"], "default", tmp_path / "learning")
    monkeypatch.setattr(Offers.model_fields["dir"], "default", tmp_path / "offers")
    # The phone actions that wait for the phone never land in the real data folder.
    monkeypatch.setattr(PhoneActions.model_fields["dir"], "default", tmp_path / "phone")
    # The decision log on waking never lands in the real data folder.
    monkeypatch.setattr(Gate.model_fields["dir"], "default", tmp_path / "gate")
    # The sycophancy check's results never land in the real data folder.
    monkeypatch.setattr(Sycophancy.model_fields["dir"], "default", tmp_path / "sycophancy")
    # The Despertador's evenings never land in the real data folder.
    monkeypatch.setattr(AlarmClock.model_fields["dir"], "default", tmp_path / "alarm_clock")
    AlarmClock.model_rebuild(force=True)
    # The nightly copy is off in tests, and never copies or lands in the real data folder; its tests turn it on.
    monkeypatch.setattr(Backup.model_fields["on"], "default", False)
    monkeypatch.setattr(Backup.model_fields["data_dir"], "default", tmp_path)
    monkeypatch.setattr(Backup.model_fields["dir"], "default", tmp_path / "backups")
    monkeypatch.setattr(Backup.model_fields["aside_dir"], "default", tmp_path / ".before-restore")
    Backup.model_rebuild(force=True)
    # The learned form never lands in the real data folder.
    monkeypatch.setattr(Form.model_fields["dir"], "default", tmp_path / "form")
    Form.model_rebuild(force=True)
    # Naming places would send a coordinate to Google or OpenStreetMap; the naming tests give a fake provider.
    monkeypatch.setattr(PlaceSettings.model_fields["provider"], "default", "off")
    PlaceSettings.model_rebuild(force=True)
    Gate.model_rebuild(force=True)
    Sycophancy.model_rebuild(force=True)
    PhoneActions.model_rebuild(force=True)
    Learning.model_rebuild(force=True)
    Offers.model_rebuild(force=True)
    Adapting.model_rebuild(force=True)
    Morning.model_rebuild(force=True)
    # The home's default widgets would add apps and a routine to every server a test starts; their tests turn them on.
    monkeypatch.setattr(Home.model_fields["defaults"], "default", False)
    Home.model_rebuild(force=True)
    Settings.model_rebuild(force=True)
