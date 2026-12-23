"""Capture marked test DB evidence and summarize executed tests without copying secrets."""
from pathlib import Path
import csv
import hashlib
import json
import re
import subprocess
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[4]
ART = ROOT / "docs/testing/artifacts/bug01-fix"
BEFORE = ROOT / "docs/testing/artifacts/bug01-before"
AFTER = ROOT / "docs/testing/artifacts/bug01-after-verified"
SCENARIOS = ["scenarioA_confirmationThroughApproval", "scenarioB_sendNewThenAddToRunningTask",
             "scenarioC_nearbyDistinctIncidentsStayIndependent", "providerStatesAndPhotoAccessRemainDistinct"]


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")


def junit(group):
    counts = dict(tests=0, failures=0, errors=0, skipped=0)
    cases = []
    for path in sorted((ROOT / f"backend-spring/target/{group}-reports").glob("TEST-*.xml")):
        suite = ET.parse(path).getroot()
        for key in counts:
            counts[key] += int(suite.get(key, "0"))
        for case in suite.findall("testcase"):
            status = "FAIL" if case.find("failure") is not None or case.find("error") is not None else "SKIP" if case.find("skipped") is not None else "PASS"
            cases.append(dict(className=case.get("classname"), test=case.get("name"), status=status, seconds=case.get("time")))
    counts["passed"] = counts["tests"] - counts["failures"] - counts["errors"] - counts["skipped"]
    return counts, cases


def database_evidence(aliases):
    # Validate all values before placing fixture UUIDs in read-only SQL.
    a, b, overseer = (str(uuid.UUID(aliases[k])) for k in ("CitizenA", "CitizenB", "Overseer"))
    reports = f"SELECT id FROM reports WHERE created_by_user_id IN ('{a}','{b}')"
    tasks = f"SELECT id FROM tasks WHERE created_by_overseer_id='{overseer}'"
    queries = {
        "reports": f"SELECT id,status,created_by_user_id,linked_task_id,upvote_count FROM reports WHERE id IN ({reports}) ORDER BY id",
        "tasks": f"SELECT id,status,assigned_staff_id,membership_revision,work_attempt_id FROM tasks WHERE id IN ({tasks}) ORDER BY id",
        "assignments": f"SELECT task_id,report_id,ended_at,end_reason FROM task_report_assignments WHERE report_id IN ({reports}) ORDER BY task_id,report_id",
        "submissions": f"SELECT id,task_id,round_number,review_decision,reviewed_by FROM task_submissions WHERE task_id IN ({tasks}) ORDER BY task_id,round_number",
        "photos": f"SELECT submission_id,report_id,ai_status,before_photo_url IS NOT NULL AS has_before,after_photo_url IS NOT NULL AS has_after FROM task_submission_photos WHERE submission_id IN (SELECT id FROM task_submissions WHERE task_id IN ({tasks})) ORDER BY submission_id,report_id",
        "checks": f"SELECT id,user_id,draft_revision,status FROM duplicate_checks WHERE user_id IN ('{a}','{b}') ORDER BY id",
        "relations": f"SELECT id,report_id,candidate_id,decision,revision FROM report_relations WHERE report_id IN ({reports}) OR candidate_id IN ({reports}) ORDER BY id",
        "decisions": f"SELECT relation_id,revision,decision,actor_id FROM report_relation_decisions WHERE relation_id IN (SELECT id FROM report_relations WHERE report_id IN ({reports}) OR candidate_id IN ({reports})) ORDER BY relation_id,revision",
        "audits": f"SELECT report_id,check_id,actor_id,status FROM report_duplicate_audits WHERE report_id IN ({reports}) ORDER BY report_id",
    }
    fields = ["'database',current_database()", "'marker',(SELECT run_id FROM test_guard.environment)"]
    fields += [f"'{name}',(SELECT COALESCE(json_agg(row_to_json(t)),'[]'::json) FROM ({query}) t)" for name, query in queries.items()]
    sql = """BEGIN READ ONLY;
DO $guard$ BEGIN
 IF current_database()<>'smart_city_duplicate_system_test' OR NOT EXISTS
 (SELECT 1 FROM test_guard.environment WHERE run_id='codex-duplicate-validation-20261222')
 THEN RAISE EXCEPTION 'BLOCKED: wrong database/marker'; END IF;
END $guard$;
""" + "SELECT json_build_object(" + ",".join(fields) + ");\nCOMMIT;"
    result = subprocess.run(["docker", "exec", "-i", "codex-duplicate-validation-20261222-postgis-1", "psql", "-X", "-qAt", "-U", "duplicate_test", "-d", "smart_city_duplicate_system_test", "-v", "ON_ERROR_STOP=1"], input=sql, capture_output=True, text=True)
    if result.returncode:
        raise SystemExit("Test DB capture failed: " + result.stderr)
    return json.loads(result.stdout.strip())


def main():
    ART.mkdir(parents=True, exist_ok=True)
    unit, unit_cases = junit("surefire")
    integration, it_cases = junit("failsafe")
    runs = []
    # Exit codes below were returned by the actual Maven processes, not inferred from assertions.
    for name, code in [("before", 1), ("after-four", 0), ("after-security", 1), ("after-timeout", 1),
                       ("after-timeout-executor", 1), ("after-final", 1), ("after-timeout-verified", 0),
                       ("after-verified", 0), ("existing-postgis", 0)]:
        log = (ROOT / f"backend-spring/target/bug01-{name}.log").read_text(encoding="utf-8", errors="replace")
        totals = [dict(zip(("tests", "failures", "errors", "skipped"), map(int, row))) for row in re.findall(r"Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)\s*$", log, re.M)]
        assert ("BUILD SUCCESS" in log) == (code == 0), name
        runs.append(dict(run=name, exitCode=code, phaseTotals=totals))
    inventory = read(ROOT / "docs/testing/artifacts/duplicate-system/production-inventory.json")
    changes = [item["path"] for item in inventory if hashlib.sha256((ROOT / item["path"]).read_bytes()).hexdigest() != item["sha256"]]
    summary = dict(branch=subprocess.check_output(["git", "branch", "--show-current"], cwd=ROOT, text=True).strip(),
                   head=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
                   unit=unit, integration=integration, runs=runs, productionChangesSincePriorInventory=changes)
    write(ART / "summary.json", summary)
    with (ART / "junit-cases.csv").open("w", newline="", encoding="utf-8-sig") as file:
        writer = csv.DictWriter(file, fieldnames=["className", "test", "status", "seconds"])
        writer.writeheader(); writer.writerows(unit_cases + it_cases)
    for scenario in SCENARIOS[:3]:
        after = read(AFTER / f"{scenario}.json")
        assert after["status"] == "PASS"
        write(ART / f"{scenario}-db.json", database_evidence(after["facts"]["aliases"]))
    samples = {}
    for scenario in SCENARIOS:
        samples[scenario] = {phase: [event for event in read(directory / f"{scenario}.json")["events"] if event.get("path") == "/api/reports/duplicate-checks"] for phase, directory in [("before", BEFORE), ("after", AFTER)]}
    write(ART / "http-exchanges.json", samples)
    # Check that every authenticated snapshot of the two concurrent HTTP requests
    # belongs to its own request actor, including REQUEST, worker and ASYNC.
    concurrent = read(AFTER / "concurrentCitizensKeepSeparateContextsAndChecks.json")
    trace_actors = {event["traceId"]: event["actor"] for event in concurrent["events"] if event.get("path") == "/api/reports/duplicate-checks"}
    for snapshot in concurrent["securityContextTrace"]:
        if snapshot.get("subject", "NONE") != "NONE":
            assert snapshot["subject"] == trace_actors[snapshot["traceId"]]
    print(json.dumps(dict(unit=unit, integration=integration, productionChanges=changes, concurrentTracesValidated=len(trace_actors)), ensure_ascii=False))


if __name__ == "__main__":
    main()
