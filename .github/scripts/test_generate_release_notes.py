"""Tests for generate_release_notes.py. The Gemini call and git/gh are faked."""

from __future__ import annotations

import json
import os
import sys
from typing import List, Sequence

import pytest

sys.path.insert(0, os.path.dirname(__file__))

import generate_release_notes as notes_module  # noqa: E402
from generate_release_notes import NotesError  # noqa: E402

LOWER = "2026-12-02T09:58:43Z"
UPPER = "2026-12-15T10:00:00Z"


class FakeRunner:
    """Answers `git log` with fixed commit times and `gh pr list` with canned PRs."""

    def __init__(self, prs: List[dict]):
        self.prs = prs
        self.commands: List[Sequence[str]] = []

    def __call__(self, command: Sequence[str]) -> str:
        self.commands.append(command)
        if command[0] == "git":
            return "2026-12-02T15:28:43+05:30" if command[-1] == "v1.1.29" else "2026-12-15T10:00:00+00:00"
        return json.dumps(self.prs)


class FakeModel:
    """Returns queued answers and records the prompts it was given."""

    def __init__(self, *answers: str):
        self.answers = list(answers)
        self.prompts: List[str] = []

    def __call__(self, prompt: str) -> str:
        self.prompts.append(prompt)
        return self.answers.pop(0)


def pr(title: str, body: str = "") -> dict:
    return {"number": 1, "title": title, "body": body}


def generate_args(tmp_path) -> List[str]:
    return ["--since-tag", "v1.1.29", "--until-sha", "abc123", "--version", "1.1.30", "--out", str(tmp_path / "whatsnew" / "whatsnew-en-US")]


def read_out(tmp_path) -> str:
    return (tmp_path / "whatsnew" / "whatsnew-en-US").read_text(encoding="utf-8")


def test_filter_drops_version_and_internal_prefixes():
    prs = [pr("v1.1.30"), pr("chore: bump"), pr("Test: flaky"), pr("ci: cache"), pr("build: agp"), pr("feat: merge transactions"), pr("fix: totals")]
    assert [p["title"] for p in notes_module.filter_prs(prs)] == ["feat: merge transactions", "fix: totals"]


def test_filter_drops_scoped_and_breaking_internal_prefixes():
    prs = [pr("chore(deps): bump agp"), pr("ci(release): cache"), pr("CI!: drop node 18"), pr("build(gradle): lock"), pr("fix(r8): keep rules"), pr("chores are now tracked")]
    assert [p["title"] for p in notes_module.filter_prs(prs)] == ["fix(r8): keep rules", "chores are now tracked"]


def test_filter_and_prompt_tolerate_missing_title_and_body():
    kept = notes_module.filter_prs([{"number": 7, "title": None, "body": None}])
    assert len(kept) == 1
    prompt = notes_module.build_prompt(kept, "1.1.30")
    assert "Title: \nDescription:\n" in prompt
    assert "None" not in prompt


def test_search_uses_both_full_utc_bounds():
    runner = FakeRunner([])
    notes_module.fetch_prs(LOWER, UPPER, runner)
    command = runner.commands[0]
    assert command[command.index("--search") + 1] == f"merged:{LOWER}..{UPPER}"
    assert command[command.index("--limit") + 1] == "500"
    assert command[command.index("--base") + 1] == "develop"
    assert command[command.index("--state") + 1] == "merged"


def test_run_returns_stdout_on_success():
    assert notes_module.run([sys.executable, "-c", "print('  ok  ')"]) == "ok"


def test_run_raises_with_stderr_on_failure():
    failing = [sys.executable, "-c", "import sys; sys.stderr.write('bad ref'); sys.exit(3)"]
    with pytest.raises(NotesError, match="bad ref"):
        notes_module.run(failing)


def test_commit_time_normalises_offsets_to_utc():
    assert notes_module.commit_time("v1.1.29", FakeRunner([])) == "2026-12-02T09:58:43Z"


def test_fetch_fails_when_result_hits_the_limit():
    with pytest.raises(NotesError, match="truncated"):
        notes_module.fetch_prs(LOWER, UPPER, FakeRunner([pr("feat: x")] * notes_module.PR_LIMIT))


def test_sanitize_strips_bullets_markdown_and_blank_lines():
    raw = "- Faster import\n\n* Fixed totals\n1. Better rules\n2) Smarter tags\n## Heading line\n   plain   \n"
    assert notes_module.sanitize(raw) == "Faster import\nFixed totals\nBetter rules\nSmarter tags\nHeading line\nplain"


@pytest.mark.parametrize(
    "raw, expected",
    [
        ("3.5x faster SMS import", "3.5x faster SMS import"),
        ("-5% fewer duplicate alerts", "-5% fewer duplicate alerts"),
        ("**Bold** budgets", "Bold budgets"),
        ("- **Merge** transactions", "Merge transactions"),
        ("Use `__Tags__` anywhere", "Use Tags anywhere"),
    ],
)
def test_sanitize_keeps_numbers_and_strips_inline_markup(raw, expected):
    assert notes_module.sanitize(raw) == expected


def test_validate_rejects_empty_and_too_long():
    with pytest.raises(NotesError, match="empty"):
        notes_module.validate("  \n - \n")
    with pytest.raises(NotesError, match="501 characters"):
        notes_module.validate("x" * 501)


def test_draft_retries_once_when_too_long():
    model = FakeModel("y" * 600, "Shorter notes")
    assert notes_module.draft_notes("prompt", model) == "Shorter notes"
    assert "600 characters" in model.prompts[1]


def test_draft_fails_when_retry_is_still_too_long():
    with pytest.raises(NotesError, match="characters; Play allows 500"):
        notes_module.draft_notes("prompt", FakeModel("y" * 600, "z" * 550))


def test_prompt_contains_style_example_and_pr_text():
    prompt = notes_module.build_prompt([pr("feat: merge", "Lets users merge transactions")], "1.1.30")
    assert notes_module.STYLE_EXAMPLE in prompt
    assert "Lets users merge transactions" in prompt
    assert "1.1.30" in prompt


def test_main_generates_notes_happy_path(tmp_path):
    runner = FakeRunner([pr("feat: merge transactions"), pr("chore: bump")])
    model = FakeModel("- Ability to merge transactions manually\n")
    assert notes_module.main(generate_args(tmp_path), model, runner) == 0
    assert read_out(tmp_path) == "Ability to merge transactions manually"
    assert "chore: bump" not in model.prompts[0]


def test_main_fails_when_no_user_facing_prs(tmp_path):
    assert notes_module.main(generate_args(tmp_path), FakeModel(), FakeRunner([pr("chore: bump")])) == 1


def test_main_reports_runner_failure(tmp_path):
    def failing_runner(command):
        raise NotesError("git log failed")

    assert notes_module.main(generate_args(tmp_path), FakeModel(), failing_runner) == 1


@pytest.mark.parametrize(
    "typed, expected",
    [
        ("Faster SMS import", "Faster SMS import"),
        ("Faster SMS import\\nFixed budget totals", "Faster SMS import\nFixed budget totals"),
        ("One\\nTwo\nThree\\n\\nFour", "One\nTwo\nThree\nFour"),
    ],
)
def test_validate_only_converts_literal_newlines(tmp_path, typed, expected):
    path = tmp_path / "notes"
    path.write_text(typed, encoding="utf-8")
    assert notes_module.main(["--validate-only", str(path)]) == 0
    assert path.read_text(encoding="utf-8") == expected


def test_validate_only_measures_length_after_conversion(tmp_path):
    path = tmp_path / "notes"
    line = "x" * 99
    path.write_text("\\n".join([line] * 5), encoding="utf-8")  # 5 * 99 + 4 newlines = 499 after conversion
    assert notes_module.main(["--validate-only", str(path)]) == 0
    path.write_text("\\n".join([line] * 5) + "\\nabc", encoding="utf-8")
    assert notes_module.main(["--validate-only", str(path)]) == 1


def test_written_file_at_the_limit_is_exactly_500_characters(tmp_path):
    path = tmp_path / "notes"
    path.write_text("\\n".join(["x" * 99] * 5) + "z", encoding="utf-8")  # 5 * 99 + 4 newlines + 1 = 500
    assert notes_module.main(["--validate-only", str(path)]) == 0
    assert len(path.read_text(encoding="utf-8")) == notes_module.MAX_NOTES_LENGTH


def test_validate_only_fails_on_missing_file(tmp_path):
    assert notes_module.main(["--validate-only", str(tmp_path / "missing")]) == 1


def test_generate_mode_requires_its_arguments():
    with pytest.raises(SystemExit):
        notes_module.main(["--since-tag", "v1.1.29"])
