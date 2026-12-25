"""Draws ReChord's README contributor grid and keeps MAINTAINERS.md in sync.

Usage:
  GH_TOKEN=... REPO=owner/name python contributors_svg.py --svg out.svg
  GH_TOKEN=... REPO=owner/name python contributors_svg.py --maintainers MAINTAINERS.md
  GH_TOKEN=... REPO=owner/name python contributors_svg.py out.svg  # legacy positional arg
"""

import argparse
import base64
import json
import os
import re
import urllib.request
from xml.sax.saxutils import escape

COLUMNS = 12
SIZE = 64
GAP = 4
# Fetched at 2x so the circles stay sharp on high-density screens.
AVATAR_PX = SIZE * 2
# Non-human accounts that may appear in commit history.
EXCLUDE = {"claude", "web-flow"}
USER_AGENT = "ReChord-Contributors-Bot"


def is_human(user):
    if not isinstance(user, dict):
        return False
    login = user.get("login") or ""
    return (
        bool(login)
        and user.get("type") == "User"
        and not login.endswith("[bot]")
        and login.lower() not in EXCLUDE
    )


def get(url, token):
    req = urllib.request.Request(url)
    req.add_header("User-Agent", USER_AGENT)
    req.add_header("Accept", "application/vnd.github+json")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(req, timeout=30) as res:
        return res.read(), res.headers


def rechord_contributors(repo, token):
    """Return repo owner first, then merged PR authors across all branches."""
    owner = repo.split("/", 1)[0]
    owner_body, _ = get(f"https://api.github.com/users/{owner}", token)
    owner_user = json.loads(owner_body)
    if not is_human(owner_user):
        raise SystemExit(f"Unexpected non-user repository owner: {owner}")

    counts = {}
    profiles = {}
    page = 1
    while True:
        body, _ = get(
            f"https://api.github.com/repos/{repo}/pulls?state=closed&per_page=100&page={page}",
            token,
        )
        batch = json.loads(body)
        if not batch:
            break
        for pr in batch:
            if not pr.get("merged_at"):
                continue
            user = pr.get("user")
            if not is_human(user):
                continue
            key = user["login"].lower()
            counts[key] = counts.get(key, 0) + 1
            profiles.setdefault(key, user)
        if len(batch) < 100:
            break
        page += 1

    owner_key = owner_user["login"].lower()
    external_keys = [k for k in counts if k != owner_key]
    external_keys.sort(key=lambda k: (-counts[k], k))
    return [owner_user] + [profiles[k] for k in external_keys]


def all_contributors(repo, token, rechord_users=None):
    """Return full repository contributors merged with any develop-only PR authors."""
    users = []
    seen = set()
    page = 1
    while True:
        body, _ = get(
            f"https://api.github.com/repos/{repo}/contributors?per_page=100&page={page}",
            token,
        )
        batch = json.loads(body)
        if not batch:
            break
        for c in batch:
            if not is_human(c):
                continue
            key = c["login"].lower()
            if key not in seen:
                seen.add(key)
                users.append(c)
        if len(batch) < 100:
            break
        page += 1

    for u in rechord_users or []:
        if not is_human(u):
            continue
        key = u["login"].lower()
        if key not in seen:
            seen.add(key)
            users.append(u)

    if not users:
        raise SystemExit("Refusing to write empty contributor list.")
    return users


def avatar(c, token):
    url = c["avatar_url"] + ("&" if "?" in c["avatar_url"] else "?") + f"s={AVATAR_PX}"
    body, headers = get(url, token)
    mime = headers.get("Content-Type", "image/png").split(";")[0]
    return f"data:{mime};base64,{base64.b64encode(body).decode()}"


def render(users, token):
    if not users:
        raise SystemExit("Refusing to render SVG with zero contributors.")
    cols = max(1, min(len(users), COLUMNS))
    rows = max(1, -(-len(users) // cols))
    width = cols * SIZE + (cols - 1) * GAP
    height = rows * SIZE + (rows - 1) * GAP
    r = SIZE // 2
    out = [
        f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" '
        f'width="{width}" height="{height}" viewBox="0 0 {width} {height}">'
    ]
    for i, c in enumerate(users):
        x = (i % cols) * (SIZE + GAP)
        y = (i // cols) * (SIZE + GAP)
        login = escape(c["login"])
        out.append(
            f'<svg x="{x}" y="{y}" width="{SIZE}" height="{SIZE}"><title>{login}</title>'
            f'<defs><pattern id="a{i}" width="{SIZE}" height="{SIZE}" patternUnits="userSpaceOnUse">'
            f'<image width="{SIZE}" height="{SIZE}" xlink:href="{avatar(c, token)}"/></pattern></defs>'
            f'<circle cx="{r}" cy="{r}" r="{r - 0.5}" stroke="#c0c0c0" stroke-width="1" fill="url(#a{i})"/></svg>'
        )
    out.append("</svg>")
    return "\n".join(out) + "\n"


def replace_marker_block(content, begin_marker, end_marker, lines):
    pattern = re.compile(
        rf"({re.escape(begin_marker)}\r?\n)(.*?)({re.escape(end_marker)})",
        re.DOTALL,
    )
    if not pattern.search(content):
        raise SystemExit(f"Missing marker pair: {begin_marker} .. {end_marker}")
    newline = "\r\n" if "\r\n" in content else "\n"
    block = newline.join(lines) + newline
    return pattern.sub(lambda m: m.group(1) + block + m.group(3), content, count=1)


def update_maintainers(path, rechord_users, full_users):
    with open(path, "r", encoding="utf-8", newline="") as f:
        content = f.read()

    rechord_lines = [f"- [@{u['login']}](https://github.com/{u['login']})" for u in rechord_users]
    full_lines = [f"- [@{u['login']}](https://github.com/{u['login']})" for u in full_users]

    updated = replace_marker_block(
        content,
        "<!-- BEGIN RECHORD CONTRIBUTORS -->",
        "<!-- END RECHORD CONTRIBUTORS -->",
        rechord_lines,
    )
    updated = replace_marker_block(
        updated,
        "<!-- BEGIN CONTRIBUTORS -->",
        "<!-- END CONTRIBUTORS -->",
        full_lines,
    )
    with open(path, "w", encoding="utf-8", newline="") as f:
        f.write(updated)


def parse_args():
    parser = argparse.ArgumentParser(description="Generate ReChord contributor SVG and MAINTAINERS.md.")
    parser.add_argument("legacy_svg", nargs="?", help="Optional positional SVG output path")
    parser.add_argument("--svg", help="Write contributor grid SVG to this path")
    parser.add_argument(
        "--scope",
        choices=("rechord", "all"),
        default="rechord",
        help="Contributors to draw in SVG (default: rechord)",
    )
    parser.add_argument("--maintainers", help="Update contributor blocks in MAINTAINERS.md")
    args = parser.parse_args()
    if args.legacy_svg and not args.svg:
        args.svg = args.legacy_svg
    if not args.svg and not args.maintainers:
        parser.error("Provide --svg <path> and/or --maintainers <path>")
    return args


def main():
    args = parse_args()
    token = os.environ.get("GH_TOKEN", "")
    repo = os.environ["REPO"]

    rechord_users = rechord_contributors(repo, token)
    full_users = None
    if args.maintainers or args.scope == "all":
        full_users = all_contributors(repo, token, rechord_users=rechord_users)

    if args.svg:
        svg_users = rechord_users if args.scope == "rechord" else full_users
        svg = render(svg_users, token)
        with open(args.svg, "w", encoding="utf-8", newline="\n") as f:
            f.write(svg)
        print(f"SVG ({args.scope}): {len(svg_users)} contributors, {len(svg) // 1024} KiB")

    if args.maintainers:
        update_maintainers(args.maintainers, rechord_users, full_users)
        print(f"MAINTAINERS: {len(rechord_users)} ReChord, {len(full_users)} total contributors")


if __name__ == "__main__":
    main()
