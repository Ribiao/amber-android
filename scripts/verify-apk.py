#!/usr/bin/env python3
"""Validate the actual release payload without needing a signing key."""

import argparse
from pathlib import Path
import re
import subprocess
import tempfile
from zipfile import ZipFile

APP = Path(__file__).resolve().parents[1] / "android/app"
BRIDGE = "github.com/Ribiao/amber-android/tunnel"
ENGINES = {"github.com/netbirdio/netbird", "tailscale.com"}


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def check_bridge(data, notices):
    with tempfile.TemporaryDirectory() as tmp:
        library = Path(tmp) / "libgojni.so"
        library.write_bytes(data)
        metadata = subprocess.check_output(["go", "version", "-m", library], text=True)
    modules = {}
    local_paths = []
    for line in metadata.splitlines():
        fields = line.split()
        if len(fields) < 3:
            continue
        if fields[0] == "dep":
            module = fields[1]
            modules[module] = fields[2]
        elif fields[0] == "=>":
            if fields[2] == "(devel)":
                # gomobile captures the staging tree, which must be anonymous.
                local_paths.append(fields[1])
            else:
                del modules[module]
                modules[fields[1]] = fields[2]
    require(BRIDGE in modules and ENGINES.issubset(modules),
            "The unified mobile bridge must include both NetBird and Tailscale")
    for path in local_paths:
        require(re.fullmatch(r"/(?:private/)?tmp/amber-mobile\.[\w-]+(?:/netbird)?", path),
                "Unexpected local Go module path")
    for module, version in modules.items():
        if module == BRIDGE:
            continue
        require(f"{module}@{version}" in notices, f"Update third-party notices for {module}@{version}")


def verify(apk):
    require(apk.is_file(), f"Release APK does not exist: {apk.name}")
    package = "com.ribiao.amber"
    subprocess.run(["zipalign", "-c", "-P", "16", "4", apk], check=True)
    info = subprocess.check_output(["aapt", "dump", "badging", apk], text=True)
    require(info.startswith(f"package: name='{package}' ") and "application-debuggable" not in info,
            "Unexpected package or debuggable build")
    require("native-code: 'arm64-v8a'" in info.splitlines(), "Expected ARM64 APK")
    require("android.permission.REQUEST_INSTALL_PACKAGES" not in info and
            "android.permission.INSTALL_PACKAGES" not in info,
            "Amber must not request package installation permissions")
    with ZipFile(apk) as archive:
        license_text = (APP.parents[1] / "LICENSE").read_bytes()
        require(archive.read("assets/LICENSE-amber.txt") == license_text, "Wrong packaged Amber license")
        notices = (APP / "src/main/assets/THIRD_PARTY_NOTICES.txt").read_bytes()
        require(archive.read("assets/THIRD_PARTY_NOTICES.txt") == notices, "Wrong packaged notices")
        for name in ("privacy_policy.txt", "privacy_policy_en.txt"):
            policy = (APP / "src/main/assets" / name).read_bytes()
            require(policy.strip() and archive.read("assets/" + name) == policy,
                    "Missing or outdated privacy policy: " + name)
        for entry in archive.infolist():
            data = archive.read(entry)
            require(not any(p in data for p in (b"/Users/", b"/var/folders/", b"/home/runner/",
                                                 b"-----BEGIN PRIVATE KEY-----")),
                    f"Private path or key marker in {entry.filename}")
            if entry.filename == "lib/arm64-v8a/libgojni.so":
                check_bridge(data, notices.decode())
        require("lib/arm64-v8a/libgojni.so" in archive.namelist(), "Missing mobile bridge")
    print(f"Verified {package} package, alignment, NetBird + Tailscale, paths and notices")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="?")
    args = parser.parse_args()
    build = APP / "build"
    verify(args.apk or build / "outputs/apk/release/app-release-unsigned.apk")
