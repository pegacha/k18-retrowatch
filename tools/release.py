"""Publish the current commit of the Android app as a GitHub release.

The phone's copy of RetroWatch checks the latest release every hour and installs it, so
running this after pushing a change is what delivers it to the phone.

Usage (from the project root):
    python tools/release.py

Needs: a clean, pushed working tree; the GitHub CLI, logged in; and the signing key in
..\\kw18-signing (see the Android App note). Releases are tagged build-N, where N is the
app's versionCode (the commit count).
"""
import shutil
import subprocess
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
ANDROID_DIR = PROJECT_ROOT / "android"
APK_PATH = ANDROID_DIR / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
SIGNING_PROPERTIES = PROJECT_ROOT.parent / "kw18-signing" / "keystore.properties"
GH = shutil.which("gh") or r"C:\Program Files\GitHub CLI\gh.exe"


def run(*command: str, cwd: Path = PROJECT_ROOT) -> str:
    result = subprocess.run(command, cwd=cwd, capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit(f"Failed: {' '.join(command)}\n{result.stdout}{result.stderr}")
    return result.stdout.strip()


def check_ready() -> None:
    if not SIGNING_PROPERTIES.exists():
        sys.exit(f"Signing key not found at {SIGNING_PROPERTIES}; the phone would refuse the update.")
    if run("git", "status", "--porcelain"):
        sys.exit("Uncommitted changes: commit them first, so the release matches a commit.")
    run("git", "fetch", "--quiet", "origin")
    if run("git", "rev-parse", "HEAD") != run("git", "rev-parse", "@{upstream}"):
        sys.exit("This commit isn't pushed (or the branch is behind): push first.")
    run(GH, "auth", "status")


def build_apk() -> None:
    gradle = ANDROID_DIR / ("gradlew.bat" if sys.platform == "win32" else "gradlew")
    run(str(gradle), ":protocol:test", ":app:assembleDebug", "--console=plain", cwd=ANDROID_DIR)


def release_notes() -> str:
    """The last commit's message, without its Co-Authored-By lines."""
    message = run("git", "log", "-1", "--format=%B")
    lines = [line for line in message.splitlines() if not line.startswith("Co-Authored-By:")]
    return "\n".join(lines).strip()


def publish(build_number: int) -> None:
    tag = f"build-{build_number}"
    commit = run("git", "rev-parse", "HEAD")
    notes = release_notes()
    asset = APK_PATH.with_name(f"RetroWatch-{tag}.apk")
    shutil.copyfile(APK_PATH, asset)

    run(
        GH, "release", "create", tag, f"{asset}",
        "--target", commit,
        "--title", f"RetroWatch build {build_number}",
        "--notes", notes,
    )
    print(f"Published {tag}. The phone installs it at its next hourly check, or on 'Check now'.")


def main() -> None:
    check_ready()
    build_number = int(run("git", "rev-list", "--count", "HEAD"))
    if run(GH, "release", "list", "--limit", "1", "--json", "tagName", "--jq", ".[].tagName") == f"build-{build_number}":
        sys.exit(f"build-{build_number} is already published.")
    build_apk()
    publish(build_number)


if __name__ == "__main__":
    main()
