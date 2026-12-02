"""Build metadata and atomic GitHub releases. Uses only Python's standard library."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "app/build.gradle.kts"
OUTPUT = ROOT / ".release"
REPO = "HL-z7/JiuLi-app"
VERSION_RE = re.compile(r'versionName = "(\d+\.\d+\.\d+)"')
CODE_RE = re.compile(r"versionCode = (\d+)")


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, encoding="utf-8").strip()


def version(text):
    name, code = VERSION_RE.search(text), CODE_RE.search(text)
    if not name or not code:
        raise ValueError("Missing versionName or versionCode")
    return name[1], int(code[1])


def bump(name, kind):
    parts = [int(p) for p in name.split(".")]
    index = {"patch": 2, "minor": 1, "major": 0}[kind]
    parts[index] += 1
    parts[index + 1:] = [0] * (2 - index)
    return ".".join(map(str, parts))


def api(path, method="GET", data=None, binary=None):
    url = path if path.startswith("https://") else "https://api.github.com/repos/" + REPO + path
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme != "https" or parsed.hostname not in ("api.github.com", "uploads.github.com"):
        raise ValueError("Unexpected GitHub API origin")
    headers = {"Authorization": "Bearer " + os.environ["GH_TOKEN"],
               "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28"}
    headers["Content-Type"] = "application/octet-stream" if binary is not None else "application/json"
    body = binary if binary is not None else (json.dumps(data).encode() if data is not None else None)
    request = urllib.request.Request(url, data=body, headers=headers, method=method)
    # Never forward an authenticated request through an HTTP redirect.
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *args, **kwargs):
            return None
    try:
        with urllib.request.build_opener(NoRedirect).open(request, timeout=120) as response:
            raw = response.read()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as error:
        if error.code == 404 and method == "GET":
            return None
        raise RuntimeError(f"GitHub API {method} returned HTTP {error.code}") from None


def set_outputs(**values):
    target = os.environ.get("GITHUB_OUTPUT")
    if target:
        with open(target, "a", encoding="utf-8") as stream:
            for key, value in values.items():
                stream.write(f"{key}={value}\n")


def release_changes(source, tag):
    def release_number(value):
        return tuple(map(int, value.removeprefix("v").split(".")))

    tags = git("tag", "--merged", source, "--list", "v*").splitlines()
    previous = max((item for item in tags if re.fullmatch(r"v\d+\.\d+\.\d+", item)
                    and release_number(item) < release_number(tag)), key=release_number, default=None)
    revision = f"{previous}..{source}" if previous else source
    log = git("log", "--no-merges", "-60", "--format=%s%x1f%b%x1e", revision)
    changes = []
    labels = {"feat": "新增", "fix": "修复", "perf": "优化", "refactor": "改进"}
    for entry in log.split("\x1e"):
        if "\x1f" not in entry:
            continue
        subject, body = entry.strip("\r\n").split("\x1f", 1)
        if re.fullmatch(r"chore: 发布 v\d+\.\d+\.\d+", subject) or "Release-Source:" in body:
            continue
        notes = re.findall(r"(?m)^Release-Note:[ \t]*([^\r\n]+)", body)
        if not notes:
            match = re.fullmatch(r"(feat|fix|perf|refactor)(?:\([^)]*\))?!?:\s*(.+)", subject)
            notes = [f"{labels[match[1]]}：{match[2]}"] if match else []
        for item in notes:
            item = item.strip()[:240]
            if item and item not in changes:
                changes.append(item)
    return changes[:20], previous


def release_body(source, tag, digest):
    changes, previous = release_changes(source, tag)
    items = "\n".join(f"- {item}" for item in changes) if changes else "此版本没有单独列出的功能变更。"
    compare = (f"\n\n[查看完整提交]("
               f"https://github.com/{REPO}/compare/{previous}...{tag})") if previous else ""
    return (f"## 更新内容\n\n{items}{compare}\n\n"
            "## 安装信息\n\nAndroid 8.0+ · arm64-v8a / x86_64\n\n"
            f"SHA-256: `{digest}`\n\n构建来源：`{source}`\n")


def prepare():
    if os.environ.get("GITHUB_REPOSITORY", REPO) != REPO:
        raise ValueError("Releases are restricted to " + REPO)
    source = git("rev-parse", "HEAD")
    tags = git("tag", "--list", "v*").splitlines()
    # A rerun after the version commit was pushed reuses that exact commit and APK version.
    for tag in reversed(tags):
        if not re.fullmatch(r"v\d+\.\d+\.\d+", tag):
            continue
        message = git("log", "-1", "--format=%B", tag)
        if git("rev-list", "-n", "1", tag) == source or f"Release-Source: {source}" in message:
            existing = api("/releases/tags/" + tag)
            if existing and not existing["draft"]:
                print("Already published:", tag)
                set_outputs(skip="true")
                return
            git("checkout", "--detach", tag)
            break
    original = BUILD.read_text(encoding="utf-8")
    name, code = version(original)
    strategy = os.environ.get("RELEASE_BUMP", "auto")
    if strategy not in ("auto", "patch", "minor", "major"):
        raise ValueError("Invalid release strategy")
    reuse = "v" + name in tags and git("rev-list", "-n", "1", "v" + name) == git("rev-parse", "HEAD")
    if not reuse:
        if strategy != "auto" or "v" + name in tags:
            name = bump(name, "patch" if strategy == "auto" else strategy)
            code += 1
        for tag in tags:
            if re.fullmatch(r"v\d+\.\d+\.\d+", tag):
                previous_name, previous_code = version(git("show", tag + ":app/build.gradle.kts"))
                if tuple(map(int, name.split("."))) <= tuple(map(int, previous_name.split("."))) or code <= previous_code:
                    raise ValueError("Release version and versionCode must exceed every previous release")
    updated = VERSION_RE.sub(f'versionName = "{name}"', original, count=1)
    updated = CODE_RE.sub(f"versionCode = {code}", updated, count=1)
    BUILD.write_text(updated, encoding="utf-8", newline="\n")
    OUTPUT.mkdir(exist_ok=True)
    metadata = {"version": name, "version_code": code, "source_sha": source, "reuse": reuse,
                "tag": "v" + name, "changed": updated != original}
    (OUTPUT / "version.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    set_outputs(skip="false", version=name)
    print("Prepared", metadata["tag"], "versionCode", code)


def publish():
    metadata = json.loads((OUTPUT / "version.json").read_text())
    source, tag = metadata["source_sha"], metadata["tag"]
    apk = OUTPUT / f"JiuLi-{metadata['version']}.apk"
    shutil.copyfile(ROOT / "app/build/outputs/apk/release/app-release.apk", apk)
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    checksum = apk.with_suffix(".apk.sha256")
    checksum.write_text(f"{digest}  {apk.name}\n", encoding="utf-8")
    git("config", "user.name", "github-actions[bot]")
    git("config", "user.email", "41898282+github-actions[bot]@users.noreply.github.com")
    if not metadata["reuse"]:
        remote = git("ls-remote", "origin", "refs/heads/main").split()[0]
        if remote != source:
            raise RuntimeError("main advanced during the build; the newer run will publish")
        if metadata["changed"]:
            git("add", "app/build.gradle.kts")
            git("commit", "-m", f"chore: 发布 {tag}\n\nRelease-Source: {source}")
        git("tag", tag)
        # Both refs succeed together; a concurrent push cannot publish an obsolete version.
        git("push", "--atomic", "origin", "HEAD:refs/heads/main", "refs/tags/" + tag)
    metadata.update(commit=git("rev-parse", "HEAD"), apk=apk.name, sha256=digest)
    manifest = OUTPUT / "release.json"
    manifest.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    release = api("/releases/tags/" + tag)
    if release and not release["draft"]:
        raise RuntimeError("Refusing to replace an already published release")
    if not release:
        body = release_body(source, tag, digest)
        release = api("/releases", "POST", {"tag_name": tag, "target_commitish": metadata["commit"],
                                           "name": "JiuLi " + tag, "body": body, "draft": True})
    for asset in release.get("assets", []):
        if asset["name"] in (apk.name, checksum.name, manifest.name):
            api("/releases/assets/" + str(asset["id"]), "DELETE")
    upload_url = release["upload_url"].split("{", 1)[0]
    for file in (apk, checksum, manifest):
        asset = api(upload_url + "?name=" + urllib.parse.quote(file.name), "POST", binary=file.read_bytes())
        if asset["size"] != file.stat().st_size:
            raise RuntimeError("Uploaded asset size mismatch")
        expected = "sha256:" + hashlib.sha256(file.read_bytes()).hexdigest()
        if asset.get("digest") and asset["digest"] != expected:
            raise RuntimeError("Uploaded asset SHA-256 mismatch")
    release = api("/releases/" + str(release["id"]), "PATCH", {"draft": False, "make_latest": "true"})
    print("Published:", release["html_url"])
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as stream:
            stream.write(f"### JiuLi {tag}\n\n[Download APK]({release['html_url']})\n\nSHA-256: `{digest}`\n")


if __name__ == "__main__":
    {"prepare": prepare, "publish": publish}[sys.argv[1]]()
