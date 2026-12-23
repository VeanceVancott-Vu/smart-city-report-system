"""Read schema and exercise constraints inside a rolled-back test transaction."""
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[4]
SQL = r"""
BEGIN;
DO $test$
DECLARE r UUID; c UUID; u UUID; t UUID;
BEGIN
 IF current_database()<>'smart_city_duplicate_system_test' OR
    NOT EXISTS(SELECT 1 FROM test_guard.environment WHERE run_id='codex-duplicate-validation-20261222')
 THEN RAISE EXCEPTION 'Refusing an unmarked database'; END IF;
 SELECT report_id,candidate_id INTO r,c FROM report_relations LIMIT 1;
 IF r IS NULL THEN RAISE EXCEPTION 'BLOCKED: HTTP relation fixtures required'; END IF;
 BEGIN
  INSERT INTO report_relations(id,report_id,candidate_id) VALUES(gen_random_uuid(),c,r);
  RAISE EXCEPTION 'FAIL: unordered pair unique constraint missing';
 EXCEPTION WHEN unique_violation THEN NULL; END;
 BEGIN
  INSERT INTO report_relations(id,report_id,candidate_id) VALUES(gen_random_uuid(),r,r);
  RAISE EXCEPTION 'FAIL: self relation check missing';
 EXCEPTION WHEN check_violation THEN NULL; END;
 BEGIN
  INSERT INTO report_relations(id,report_id,candidate_id) VALUES(gen_random_uuid(),r,gen_random_uuid());
  RAISE EXCEPTION 'FAIL: relation FK missing';
 EXCEPTION WHEN foreign_key_violation THEN NULL; END;
 SELECT report_id,user_id INTO r,u FROM report_upvotes LIMIT 1;
 IF r IS NULL THEN RAISE EXCEPTION 'BLOCKED: vote fixture required'; END IF;
 BEGIN
  INSERT INTO report_upvotes(report_id,user_id) VALUES(r,u);
  RAISE EXCEPTION 'FAIL: vote unique constraint missing';
 EXCEPTION WHEN unique_violation THEN NULL; END;
 SELECT task_id,report_id INTO t,r FROM task_report_assignments WHERE ended_at IS NULL LIMIT 1;
 BEGIN
  INSERT INTO task_report_assignments(id,task_id,report_id) VALUES(gen_random_uuid(),t,r);
  RAISE EXCEPTION 'FAIL: current assignment unique constraint missing';
 EXCEPTION WHEN unique_violation THEN NULL; END;
 BEGIN
  UPDATE reports SET location=NULL WHERE id=r;
  RAISE EXCEPTION 'FAIL: generated location constraint missing';
 EXCEPTION WHEN generated_always THEN NULL; END;
END $test$;
ROLLBACK;
SELECT json_build_object(
 'database',current_database(),'postgis',postgis_version(),'status','PASS',
 'rolledBackConstraintProbes',ARRAY['unordered pair UNIQUE','self relation CHECK','relation FK','vote UNIQUE','current assignment UNIQUE','generated location'],
 'indexes',(SELECT json_agg(json_build_object('name',indexname,'definition',indexdef)) FROM pg_indexes
   WHERE schemaname='public' AND indexname IN ('idx_reports_open_geography','idx_relation_unordered_pair','idx_current_report_assignment','report_upvotes_report_user_unique','idx_duplicate_check_expiry')),
 'columns',(SELECT json_agg(json_build_object('table',table_name,'column',column_name,'type',data_type,'generated',is_generated)) FROM information_schema.columns
   WHERE table_schema='public' AND ((table_name='tasks' AND column_name='membership_revision') OR (table_name='reports' AND column_name='location')))
);
"""

if __name__ == "__main__":
    result = subprocess.run(["docker", "exec", "-i", "codex-duplicate-validation-20261222-postgis-1", "psql", "-X", "-qAt",
                             "-U", "duplicate_test", "-d", "smart_city_duplicate_system_test", "-v", "ON_ERROR_STOP=1"],
                            input=SQL, text=True, capture_output=True)
    if result.returncode:
        raise SystemExit("BLOCKED/FAIL schema probe: " + result.stderr.strip())
    evidence = json.loads(result.stdout.strip())
    assert len(evidence["indexes"]) == 5
    assert len(evidence["columns"]) == 2
    path = ROOT / "docs/testing/artifacts/duplicate-system/schema-constraints.json"
    path.write_text(json.dumps(evidence, ensure_ascii=False, indent=2), encoding="utf-8")
    print("PASS: 6 rolled-back constraint probes, 5 indexes, 2 columns on marked PostGIS test database")
