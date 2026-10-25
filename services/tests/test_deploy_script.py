"""release.sh and deploy.sh, run for real in a throwaway repository with ssh, rsync, curl, systemd-run and Gradle stubbed.

The stubs write every call to a log, so each test reads what would have reached the build machine or brainserver.
Nothing here builds the app or talks to a server.
"""

import json
import os
import shutil
import stat
import subprocess
from pathlib import Path

import pytest

REPO = Path(__file__).resolve().parents[2]
SCRIPTS = ["deploy.sh", "release.sh", "serve_ports.py", "report.py"]

SERVE = """https://brainserver.example.ts.net (tailnet only)
|-- / proxy http://127.0.0.1:8080

https://brainserver.example.ts.net:8443 (tailnet only)
|-- / proxy http://127.0.0.1:3000

https://brainserver.example.ts.net:8444 (tailnet only)
|-- / proxy http://127.0.0.1:8000
"""

SSH = r"""#!/usr/bin/env bash
echo "ssh $*" >> "$STUB/log"
cmd="${@: -1}"
case "$cmd" in
  *"tailscale serve status"*)
    n=$(cat "$STUB/serve_calls" 2>/dev/null || echo 0); echo $((n + 1)) > "$STUB/serve_calls"
    if [ "$n" -gt 0 ] && [ -f "$STUB/serve_after" ]; then cat "$STUB/serve_after"; else cat "$STUB/serve_before"; fi ;;
  *"docker inspect"*) echo "sha256:old brainserver-medra" ;;
  *"cat "*medra.json*) cat "$STUB/remote_medra.json" ;;
esac
exit 0
"""

RSYNC = r"""#!/usr/bin/env bash
echo "rsync $*" >> "$STUB/log"
last="${@: -1}"
case "$last" in *medra.json) cp "${@: -2:1}" "$STUB/remote_medra.json" ;; esac
exit 0
"""

CURL = r"""#!/usr/bin/env bash
echo "curl $*" >> "$STUB/log"
case "$(cat "$STUB/health")" in
  ok) exit 0 ;;
  after-rollback) grep -q -- "--no-build" "$STUB/log" && exit 0 || exit 7 ;;
  *) exit 7 ;;
esac
"""

SYSTEMD_RUN = r"""#!/usr/bin/env bash
echo "systemd-run $*" >> "$STUB/log"
while [ $# -gt 0 ]; do
  case "$1" in --user|--scope|-q) shift ;; -p) shift 2 ;; *) break ;; esac
done
exec "$@"
"""

GRADLE = r"""#!/usr/bin/env bash
echo "gradle $*" >> "$STUB/log"
case "$*" in
  *assembleRelease*)
    [ -f "$STUB/gradle_fails" ] && exit 1
    out=app/build/outputs/apk/release; mkdir -p "$out"
    echo apk > "$out/app-release.apk"
    echo '{"elements":[{"versionCode":321,"versionName":"2026.10.24-abc1234"}]}' > "$out/output-metadata.json" ;;
esac
exit 0
"""

NOTES = {"title": "Una versión de prueba", "items": [{"icon": "bell", "text": "Algo nuevo & útil"}], "images": ["a.png"]}


def write(path: Path, text: str, executable: bool = False) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    if executable:
        path.chmod(path.stat().st_mode | stat.S_IEXEC)


def git(root: Path, *args: str) -> None:
    subprocess.run(["git", "-c", "core.hooksPath=/dev/null", "-C", str(root), *args], check=True, capture_output=True)


@pytest.fixture
def setup(tmp_path):
    root, stub, bin_dir = tmp_path / "repo", tmp_path / "stub", tmp_path / "bin"
    for name in SCRIPTS:
        target = root / "deploy/brainserver" / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(REPO / "deploy/brainserver" / name, target)
    write(root / "deploy/notes/latest.json", json.dumps(NOTES))
    write(root / "deploy/notes/images/a.png", "png")
    write(root / ".gitignore", "apps/android/app/build/\ndocs/local/\n")
    write(root / "apps/android/.keep", "")
    for name, text in {"ssh": SSH, "rsync": RSYNC, "curl": CURL, "systemd-run": SYSTEMD_RUN, "gradle": GRADLE}.items():
        write(bin_dir / name, text, executable=True)
    stub.mkdir()
    write(stub / "serve_before", SERVE)
    write(stub / "health", "ok")
    write(tmp_path / "shot.png", "shot")
    git(root, "init", "-q", "-b", "main")
    git(root, "add", "-A")
    git(root, "-c", "user.name=Jose", "-c", "user.email=jose@example.com", "commit", "-q", "-m", "feat: first")
    git(root, "update-ref", "refs/remotes/origin/main", "HEAD")

    def release(*args: str, **env: str) -> subprocess.CompletedProcess:
        full_env = {
            **os.environ,
            "PATH": f"{bin_dir}:{os.environ['PATH']}",
            "STUB": str(stub),
            "MEDRA_GRADLE": str(bin_dir / "gradle"),
            "MEDRA_TESTS_FAST": "true",
            "MEDRA_TESTS_FULL": "echo full > \"$STUB/full\"",
            "MEDRA_HEALTH_TIMEOUT": "0",
            "MEDRA_HEALTH_INTERVAL": "0",
            "MEDRA_URL": "https://brainserver.example.ts.net:8444",
            **env,
        }
        return subprocess.run(
            ["bash", str(root / "deploy/brainserver/release.sh"), *args],
            cwd=root, env=full_env, capture_output=True, text=True, timeout=60,
        )

    def log() -> str:
        path = stub / "log"
        return path.read_text() if path.exists() else ""

    return root, stub, release, log, tmp_path


def test_a_dry_run_touches_neither_gradle_nor_the_server_and_writes_the_page(setup):
    root, _, release, log, tmp_path = setup
    done = release("--dry-run", "--shot", str(tmp_path / "shot.png"))
    assert done.returncode == 0, done.stderr
    assert log() == ""
    assert "systemd-run --user --scope -q -p MemoryMax=4G -p MemorySwapMax=0" in done.stderr
    assert "--max-workers=2" in done.stderr and "--stop" in done.stderr
    assert "docker compose up -d --build" in done.stderr and "/health" in done.stderr
    pages = list((root / "docs/local/novedades").glob("*.html"))
    assert len(pages) == 1
    page = pages[0].read_text()
    assert "Una versión de prueba" in page and "Algo nuevo &amp; útil" in page
    # The pictures go inside the page, so the one file can be sent as it is.
    assert 'alt="a.png"' in page and 'alt="shot.png"' in page and page.count('src="data:image/png;base64,') == 2


def test_a_release_builds_inside_a_memory_scope_waits_for_health_and_hands_out_the_app(setup):
    root, stub, release, log, _ = setup
    done = release()
    assert done.returncode == 0, done.stderr
    calls = log()
    assert "systemd-run --user --scope -q -p MemoryMax=4G -p MemorySwapMax=0" in calls
    assert "--max-workers=2 -Dorg.gradle.jvmargs=-Xmx2g -Pkotlin.compiler.execution.strategy=in-process :app:assembleRelease" in calls
    assert "gradle --stop" in calls
    assert "docker tag sha256:old brainserver-medra:previous" in calls
    assert calls.index("docker compose up -d --build") < calls.index("curl") < calls.index("medra.apk")
    assert json.loads((stub / "remote_medra.json").read_text())["version_code"] == 321
    assert (root / "docs/local/novedades/321.html").is_file()
    assert "--no-build" not in calls


def test_a_tree_with_changes_is_refused_before_anything_runs(setup):
    root, _, release, log, _ = setup
    write(root / "deploy/notes/latest.json", "{}")
    done = release()
    assert done.returncode == 10
    assert log() == ""


@pytest.mark.parametrize(
    "who, message",
    [
        (("Jose", "jose@example.com"), "fix: x\n\nCo-Authored-By: Someone <someone@example.com>"),
        (("Claude", "noreply@anthropic.com"), "fix: x"),
        (("Jose", "jose@example.com"), "fix: x\n\nGenerated with Claude Code"),
    ],
)
def test_a_commit_that_names_an_ai_is_refused(setup, who, message):
    root, _, release, log, _ = setup
    write(root / "x.txt", "x")
    git(root, "add", "x.txt")
    git(root, "-c", f"user.name={who[0]}", "-c", f"user.email={who[1]}", "commit", "-q", "-m", message)
    done = release()
    assert done.returncode == 11, done.stderr
    assert log() == ""


def test_a_pushed_commit_is_not_checked_again(setup):
    root, _, release, _, _ = setup
    write(root / "x.txt", "x")
    git(root, "add", "x.txt")
    git(root, "-c", "user.name=Claude", "-c", "user.email=a@b.c", "commit", "-q", "-m", "old")
    git(root, "update-ref", "refs/remotes/origin/main", "HEAD")
    assert release("--dry-run").returncode == 0


def test_failing_tests_stop_the_release_and_full_runs_the_other_set(setup):
    _, stub, release, log, _ = setup
    done = release(MEDRA_TESTS_FAST="false")
    assert done.returncode == 12
    assert log() == ""
    assert release("--full").returncode == 0
    assert (stub / "full").is_file()


def test_a_failed_build_stops_gradle_and_goes_no_further(setup):
    _, stub, release, log, _ = setup
    write(stub / "gradle_fails", "")
    done = release()
    assert done.returncode != 0
    assert "gradle --stop" in log()
    assert "ssh" not in log()


def test_a_server_that_does_not_answer_goes_back_to_the_previous_image(setup):
    root, stub, release, log, _ = setup
    write(stub / "health", "after-rollback")
    done = release()
    assert done.returncode == 5, done.stderr
    calls = log()
    assert "docker tag brainserver-medra:previous brainserver-medra:latest && docker compose up -d --no-build" in calls
    assert "medra.apk" not in calls
    assert "previous image runs again" in done.stderr
    assert not (root / "docs/local/novedades").exists()


def test_a_change_to_another_port_stops_before_the_app_is_handed_out(setup):
    _, stub, release, log, _ = setup
    write(stub / "serve_after", SERVE.replace("127.0.0.1:3000", "127.0.0.1:8000"))
    done = release()
    assert done.returncode == 4, done.stderr
    assert "medra.apk" not in log()


def test_a_port_missing_before_the_deploy_stops_it_untouched(setup):
    _, stub, release, log, _ = setup
    write(stub / "serve_before", SERVE.split("\n\n", 1)[1])
    done = release()
    assert done.returncode == 3, done.stderr
    assert "docker compose" not in log()


def test_serve_ports_reads_each_block_and_443_without_a_port():
    status = SERVE + "\n# Funnel off\n"
    done = subprocess.run(
        ["python3", str(REPO / "deploy/brainserver/serve_ports.py"), "443", "8443"],
        input=status, capture_output=True, text=True,
    )
    assert done.returncode == 0
    assert "[443]\nhttps://brainserver.example.ts.net (tailnet only)\n|-- / proxy http://127.0.0.1:8080" in done.stdout
    assert "127.0.0.1:3000" in done.stdout and "127.0.0.1:8000" not in done.stdout
