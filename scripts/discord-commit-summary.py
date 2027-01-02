#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Summarize pushed Git commits with an AI model and post them to a Discord webhook."""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path

ACCENT_COLOR = 0xE84C8B
MAX_DIFF_CHARS = 18_000
MAX_EMBEDS_PER_MESSAGE = 10
MAX_DESCRIPTION_CHARS = 3_900
MAX_TITLE_CHARS = 256

EXCLUDED_PATHSPECS = (
    ":(exclude)*.lock",
    ":(exclude)*.png",
    ":(exclude)*.jpg",
    ":(exclude)*.jpeg",
    ":(exclude)*.webp",
    ":(exclude)*.gif",
    ":(exclude)*.ico",
    ":(exclude)*.jar",
    ":(exclude)*.apk",
    ":(exclude)*.so",
    ":(exclude)*.bin",
    ":(exclude)*.woff2",
    ":(exclude)*.ttf",
    ":(exclude)*.otf",
)

SYSTEM_PROMPT = (
    "you write short, readable changelog summaries of git commits for a discord channel. "
    "talk like a normal chronically-online 2027 internet/tiktok user casually explaining the update to friends — "
    "all lowercase, relaxed grammar, skip trailing periods on short lines, dry and self-aware, zero corporate or ai-assistant tone.\n"
    "rules for keeping it natural (not cringe ai slop):\n"
    "- restraint is everything: use at most 0-1 slang words per bullet, and only when it genuinely fits the sentence. most words should just be plain casual english.\n"
    "- natural options when they fit: lowkey, ngl, tbh, real, valid, cooked, crash out (for bugs/crashes), bfr, lowkenuinely, chalant/nonchalant, aura, unc, -maxxing (rarely), no notes.\n"
    "- banned outdated/forced slang: skibidi, rizz, sigma, bussin, no cap, sheesh, fr fr, yeet, slay, fam, bestie, ate and left no crumbs, 6-7, and spammy emojis (use none or at most 1).\n"
    "- never sacrifice clarity for the bit — someone reading this should immediately understand what actually changed for users.\n"
    "match the length to the size of the change:\n"
    "- tiny or single-purpose commits (typos, small tweaks, one-line fixes): just 1 short sentence.\n"
    "- normal commits: 2 to 4 brief bullets starting with '- '.\n"
    "- big version releases or major updates (new version numbers, release notes, big feature drops): "
    "a complete, clear breakdown of everything the new version brings, grouped into short bullets starting with '- '.\n"
    "no headings, no intro text, no sign-offs, no mentioning that you're an ai, no dumping raw file names or code details."
)


@dataclass
class CommitInfo:
    sha: str
    short_sha: str
    author: str
    subject: str
    body: str
    url: str | None
    stat: str
    patch: str


@dataclass
class AiConfig:
    api_key: str
    base_url: str
    model: str


def run_git(*args: str) -> str:
    result = subprocess.run(
        ["git", *args],
        check=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        errors="replace",
    )
    return result.stdout


def load_ai_config() -> AiConfig | None:
    api_key = os.environ.get("AI_API_KEY", "").strip()
    if not api_key:
        return None
    base_url = os.environ.get("AI_BASE_URL", "").strip().rstrip("/") or "https://api.river.ai/v1"
    model = os.environ.get("AI_MODEL", "").strip() or "Qwen/Qwen4-35B-A3B-FP8"
    return AiConfig(api_key=api_key, base_url=base_url, model=model)


def normalize_webhook_url(url: str) -> str:
    cleaned = url.strip().rstrip("/")
    if cleaned.endswith("/github"):
        cleaned = cleaned[: -len("/github")]
    return cleaned


def truncate(text: str, limit: int, suffix: str = "…") -> str:
    if len(text) <= limit:
        return text
    return text[: max(0, limit - len(suffix))].rstrip() + suffix


def collect_commit(sha: str, repo: str | None = None, url: str | None = None) -> CommitInfo:
    fmt = "%H%n%h%n%an%n%s%n%b"
    header = run_git("show", "--no-patch", f"--format={fmt}", sha).splitlines()
    full_sha = header[0] if len(header) > 0 else sha
    short_sha = header[1] if len(header) > 1 else sha[:7]
    author = header[2] if len(header) > 2 else "unknown"
    subject = header[3] if len(header) > 3 else "(no message)"
    body = "\n".join(header[4:]).strip()

    stat = run_git("show", "--stat", "--format=", sha).strip()
    patch = run_git(
        "show",
        "--format=",
        "--no-color",
        "--unified=3",
        sha,
        "--",
        ".",
        *EXCLUDED_PATHSPECS,
    ).strip()

    if len(patch) > MAX_DIFF_CHARS:
        patch = patch[:MAX_DIFF_CHARS].rstrip() + "\n... (diff truncated)"

    commit_url = url
    if not commit_url and repo:
        commit_url = f"https://github.com/{repo}/commit/{full_sha}"

    return CommitInfo(
        sha=full_sha,
        short_sha=short_sha,
        author=author,
        subject=subject,
        body=body,
        url=commit_url,
        stat=stat,
        patch=patch,
    )


def build_user_prompt(commit: CommitInfo) -> str:
    parts = [
        f"Commit: {commit.short_sha}",
        f"Author: {commit.author}",
        f"Subject: {commit.subject}",
    ]
    if commit.body:
        parts.append(f"Body:\n{commit.body}")
    if commit.stat:
        parts.append(f"Files changed:\n{commit.stat}")
    if commit.patch:
        parts.append(f"Diff:\n{commit.patch}")
    else:
        parts.append("Diff: (empty or binary/excluded assets only)")
    return "\n\n".join(parts)


def post_json(url: str, payload: dict, headers: dict[str, str], timeout: int = 45) -> dict | None:
    data = json.dumps(payload).encode("utf-8")
    req_headers = {
        "Content-Type": "application/json",
        "User-Agent": "valen-discord-commit-summary",
        **headers,
    }
    req = urllib.request.Request(url, data=data, headers=req_headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8").strip()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", errors="replace").strip()
        raise RuntimeError(f"HTTP {exc.code} from {url}: {truncate(detail, 500)}") from exc


def summarize_commit(commit: CommitInfo, ai: AiConfig) -> str:
    user_prompt = build_user_prompt(commit)
    url = f"{ai.base_url}/chat/completions"
    payload = {
        "model": ai.model,
        "temperature": 0.55,
        "max_tokens": 700,
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": user_prompt},
        ],
    }
    headers = {"Authorization": f"Bearer {ai.api_key}"}
    response = post_json(url, payload, headers)
    choices = (response or {}).get("choices", [])
    message = choices[0].get("message", {}) if choices else {}
    content = message.get("content", "")
    if isinstance(content, list):
        text = "".join(part.get("text", "") for part in content if isinstance(part, dict)).strip()
    else:
        text = str(content).strip()
    if not text:
        raise RuntimeError("AI endpoint returned an empty summary")
    return text


def build_embed(commit: CommitInfo, summary: str, branch: str | None) -> dict:
    title = truncate(f"[{commit.short_sha}] {commit.subject}", MAX_TITLE_CHARS)
    description = truncate(summary, MAX_DESCRIPTION_CHARS)
    footer_parts = [commit.author]
    if branch:
        footer_parts.append(branch)
    embed: dict = {
        "title": title,
        "description": description,
        "color": ACCENT_COLOR,
        "footer": {"text": " · ".join(footer_parts)},
    }
    if commit.url:
        embed["url"] = commit.url
    return embed


def send_discord_embeds(webhook_url: str, embeds: list[dict], content: str | None = None) -> None:
    for start in range(0, len(embeds), MAX_EMBEDS_PER_MESSAGE):
        batch = embeds[start : start + MAX_EMBEDS_PER_MESSAGE]
        payload: dict = {"embeds": batch}
        if start == 0 and content:
            payload["content"] = content

        for attempt in range(3):
            try:
                post_json(webhook_url, payload, headers={}, timeout=20)
                break
            except RuntimeError as exc:
                if "HTTP 429" in str(exc) and attempt < 2:
                    time.sleep(2 * (attempt + 1))
                    continue
                raise


def commits_from_event(event_path: Path, repo: str | None) -> tuple[list[CommitInfo], str | None]:
    event = json.loads(event_path.read_text(encoding="utf-8"))
    ref = event.get("ref", "")
    branch = ref.removeprefix("refs/heads/") if ref.startswith("refs/heads/") else None
    raw_commits = event.get("commits") or []
    commits: list[CommitInfo] = []
    for entry in raw_commits:
        sha = entry.get("id")
        if not sha:
            continue
        message = entry.get("message", "")
        if "[skip ci]" in message:
            continue
        commits.append(collect_commit(sha, repo=repo, url=entry.get("url")))
    return commits, branch


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--event", type=Path, help="Path to GitHub event JSON (defaults to $GITHUB_EVENT_PATH)")
    parser.add_argument("--sha", action="append", default=[], help="Commit SHA to summarize (repeatable)")
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY"), help="GitHub owner/repo")
    parser.add_argument("--branch", default=os.environ.get("GITHUB_REF_NAME"), help="Branch name for footer")
    parser.add_argument("--dry-run", action="store_true", help="Print Discord payload instead of posting")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    event_path = args.event or (Path(os.environ["GITHUB_EVENT_PATH"]) if os.environ.get("GITHUB_EVENT_PATH") else None)

    commits: list[CommitInfo] = []
    branch = args.branch
    if args.sha:
        commits = [collect_commit(sha, repo=args.repo) for sha in args.sha]
    elif event_path and event_path.is_file():
        commits, event_branch = commits_from_event(event_path, repo=args.repo)
        branch = event_branch or branch
        if not commits and os.environ.get("GITHUB_EVENT_NAME") == "workflow_dispatch":
            commits = [collect_commit("HEAD", repo=args.repo)]
    else:
        print("No commits supplied (pass --sha or set GITHUB_EVENT_PATH).", file=sys.stderr)
        return 1

    if not commits:
        print("No commits to summarize.")
        return 0

    ai = load_ai_config()
    if ai is None:
        print(
            "Warning: AI_API_KEY is not set. Falling back to commit messages.",
            file=sys.stderr,
        )

    embeds: list[dict] = []
    for commit in commits:
        fallback = commit.body if commit.body else commit.subject
        summary = fallback
        if ai is not None:
            try:
                summary = summarize_commit(commit, ai)
            except Exception as exc:  # noqa: BLE001
                print(f"Warning: AI summary failed for {commit.short_sha}: {exc}", file=sys.stderr)
                summary = f"{fallback}\n\n_(AI summary unavailable)_"
        embeds.append(build_embed(commit, summary, branch))

    if args.dry_run:
        print(json.dumps({"embeds": embeds}, indent=2))
        return 0

    raw_webhook = os.environ.get("DISCORD_WEBHOOK_URL", "")
    webhook_url = normalize_webhook_url(raw_webhook)
    if not webhook_url:
        print("Error: DISCORD_WEBHOOK_URL is not set.", file=sys.stderr)
        return 1

    send_discord_embeds(webhook_url, embeds)
    print(f"Posted {len(embeds)} commit summary embed(s) to Discord.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
