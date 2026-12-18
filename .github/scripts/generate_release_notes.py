"""Draft or validate Play Store release notes for a Finlight release.

Generate mode drafts plain-language notes with Gemini from the PRs merged into
`develop` between the previous release tag and the released commit:

    python generate_release_notes.py --since-tag v1.1.29 --until-sha <sha> \
        --version 1.1.30 --out whatsnew/whatsnew-en-US

Validate mode applies the same rules to notes the owner typed (a literal "\\n"
marks a line break) and rewrites the file in place, without calling any API:

    python generate_release_notes.py --validate-only whatsnew/whatsnew-en-US

Exit code 0 on success, non-zero on any failure.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from datetime import datetime, timezone
from typing import Callable, List, Optional, Sequence

MAX_NOTES_LENGTH = 500
PR_LIMIT = 500
DEFAULT_MODEL = "gemini-3.5-flash-lite"
VERSION_TITLE = re.compile(r"^v\d+\.\d+\.\d+$")
# Internal-only PR types, with or without a scope or breaking marker: "chore:", "chore(deps):", "ci!:".
SKIPPED_TITLE = re.compile(r"^(?:chore|test|ci|build)(?:\([^)]*\))?!?:", re.IGNORECASE)
# A list marker or heading only counts when whitespace follows it, so "3.5x faster" and "**Bold**" survive.
LEADING_MARKUP = re.compile(r"^\s*(?:[-*•+]|\d+[.)]|#+)\s+")
INLINE_MARKUP = re.compile(r"\*\*|__|`")

STYLE_EXAMPLE = """Account renaming preserves SMS mapping
Ability to un merge the merged transactions
Ability to merge transactions manually
Improved ignore rule set
Self transfer transactions will not be considered for calculations"""


class NotesError(Exception):
    """Raised when notes can't be produced or fail validation."""


def run(command: Sequence[str]) -> str:
    """Run a command and return its stdout, raising NotesError on failure."""
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise NotesError(f"{' '.join(command)} failed: {result.stderr.strip()}")
    return result.stdout.strip()


def to_utc_iso(git_date: str) -> str:
    """Normalise a git ISO-8601 committer date to YYYY-MM-DDTHH:MM:SSZ."""
    parsed = datetime.fromisoformat(git_date.strip())
    return parsed.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def commit_time(ref: str, runner: Callable[[Sequence[str]], str] = run) -> str:
    """Committer time of a ref as a UTC ISO timestamp."""
    return to_utc_iso(runner(["git", "log", "-1", "--format=%cI", ref]))


def build_search(lower_iso: str, upper_iso: str) -> str:
    """GitHub search qualifier for PRs merged inside the closed window."""
    return f"merged:{lower_iso}..{upper_iso}"


def fetch_prs(lower_iso: str, upper_iso: str, runner: Callable[[Sequence[str]], str] = run) -> List[dict]:
    """PRs merged into develop inside the window. Fails on possible truncation."""
    output = runner(
        [
            "gh", "pr", "list",
            "--base", "develop",
            "--state", "merged",
            "--search", build_search(lower_iso, upper_iso),
            "--json", "number,title,body",
            "--limit", str(PR_LIMIT),
        ]
    )
    prs = json.loads(output or "[]")
    if len(prs) >= PR_LIMIT:
        raise NotesError(f"{len(prs)} PRs returned, which hits --limit {PR_LIMIT}; the list may be truncated")
    return prs


def filter_prs(prs: Sequence[dict]) -> List[dict]:
    """Drop version PRs and chore/test/ci/build PRs."""
    kept = []
    for pr in prs:
        title = (pr.get("title") or "").strip()
        if VERSION_TITLE.match(title) or SKIPPED_TITLE.match(title):
            continue
        kept.append(pr)
    return kept


def build_prompt(prs: Sequence[dict], version: str) -> str:
    """Prompt asking for user-facing notes in the owner's style."""
    changes = "\n\n".join(f"Title: {pr.get('title') or ''}\nDescription:\n{pr.get('body') or ''}" for pr in prs)
    return (
        f"Write the Google Play release notes for version {version} of Finlight, "
        "a privacy-first personal finance app.\n"
        "Rules:\n"
        "- Write for non-technical end users.\n"
        "- One short line per user-visible change; merge related changes into one line.\n"
        "- Leave out refactors, tests, CI, audits and internal-only fixes.\n"
        "- No PR or issue numbers, no commit prefixes, no class or file names.\n"
        "- Plain text only: no bullets, numbering or markdown.\n"
        f"- At most {MAX_NOTES_LENGTH} characters in total.\n\n"
        f"Match the style of this earlier release:\n{STYLE_EXAMPLE}\n\n"
        f"Changes in this release:\n\n{changes}"
    )


def convert_input(text: str) -> str:
    """Turn the owner's literal "\\n" sequences into real line breaks."""
    return text.replace("\\n", "\n")


def sanitize(text: str) -> str:
    """Strip list markers, headings, bold/code markup and blank lines, trimming every line."""
    lines = (INLINE_MARKUP.sub("", LEADING_MARKUP.sub("", line)).strip() for line in text.splitlines())
    return "\n".join(line for line in lines if line)


def validate(text: str) -> str:
    """Sanitise and enforce the Play limits, returning the final notes."""
    notes = sanitize(text)
    if not notes:
        raise NotesError("release notes are empty")
    if len(notes) > MAX_NOTES_LENGTH:
        raise NotesError(f"release notes are {len(notes)} characters; Play allows {MAX_NOTES_LENGTH}")
    return notes


def draft_notes(prompt: str, ask_model: Callable[[str], str]) -> str:
    """Ask the model, retrying once with a shorter-notes request if too long."""
    notes = sanitize(ask_model(prompt))
    if len(notes) > MAX_NOTES_LENGTH:
        retry = (
            f"{prompt}\n\nYour previous answer was {len(notes)} characters. "
            f"Rewrite it in at most {MAX_NOTES_LENGTH} characters:\n{notes}"
        )
        notes = ask_model(retry)
    return validate(notes)


def gemini_model() -> Callable[[str], str]:  # pragma: no cover - needs the network
    from google import genai

    api_key = os.environ.get("GEMINI_API_KEY")
    if not api_key:
        raise NotesError("GEMINI_API_KEY is not set")
    client = genai.Client(api_key=api_key)
    model = os.environ.get("GEMINI_MODEL", DEFAULT_MODEL)

    def ask(prompt: str) -> str:
        response = client.models.generate_content(model=model, contents=prompt)
        return response.text or ""

    return ask


def write_notes(path: str, notes: str) -> None:
    directory = os.path.dirname(path)
    if directory:
        os.makedirs(directory, exist_ok=True)
    with open(path, "w", encoding="utf-8") as handle:
        # No trailing newline: the upload action sends the file to Play as-is, and Play counts every character.
        handle.write(notes)


def generate(args: argparse.Namespace, ask_model: Callable[[str], str], runner: Callable[[Sequence[str]], str]) -> str:
    lower = commit_time(args.since_tag, runner)
    upper = commit_time(args.until_sha, runner)
    prs = filter_prs(fetch_prs(lower, upper, runner))
    if not prs:
        raise NotesError(f"no user-facing PRs were merged into develop between {lower} and {upper}")
    return draft_notes(build_prompt(prs, args.version), ask_model)


def parse_args(argv: Optional[Sequence[str]]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--validate-only", metavar="PATH", help="validate an existing notes file in place")
    parser.add_argument("--since-tag", help="previous release tag (lower bound)")
    parser.add_argument("--until-sha", default="HEAD", help="released commit (upper bound), default HEAD")
    parser.add_argument("--version", help="version being released")
    parser.add_argument("--out", help="where to write the notes")
    args = parser.parse_args(argv)
    if not args.validate_only and not (args.since_tag and args.version and args.out):
        parser.error("generate mode needs --since-tag, --version and --out")
    return args


def main(
    argv: Optional[Sequence[str]] = None,
    ask_model: Optional[Callable[[str], str]] = None,
    runner: Callable[[Sequence[str]], str] = run,
) -> int:
    args = parse_args(argv)
    try:
        if args.validate_only:
            with open(args.validate_only, encoding="utf-8") as handle:
                notes = validate(convert_input(handle.read()))
            write_notes(args.validate_only, notes)
        else:
            notes = generate(args, ask_model or gemini_model(), runner)
            write_notes(args.out, notes)
    except (NotesError, OSError, ValueError) as error:
        print(f"release notes: {error}", file=sys.stderr)
        return 1
    print(notes)
    return 0


if __name__ == "__main__":
    sys.exit(main())
