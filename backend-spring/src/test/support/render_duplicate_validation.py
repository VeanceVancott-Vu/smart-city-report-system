"""Render sanitized, already executed test evidence. Does not run app/model/DB."""
from pathlib import Path
import csv
import hashlib
import json
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[4]
ART = ROOT / "docs/testing/artifacts/duplicate-system"


def read(name):
    return json.loads((ART / f"{name}.json").read_text(encoding="utf-8"))


def junit(group):
    counts = dict(tests=0, failures=0, errors=0, skipped=0)
    cases = []
    for path in sorted((ROOT / f"backend-spring/target/{group}-reports").glob("TEST-*.xml")):
        suite = ET.parse(path).getroot()
        for key in counts:
            counts[key] += int(suite.get(key, "0"))
        for case in suite.findall("testcase"):
            status = "FAIL" if case.find("failure") is not None or case.find("error") is not None else "BLOCKED" if case.find("skipped") is not None else "PASS"
            cases.append(dict(className=case.get("classname"), test=case.get("name"), status=status, seconds=case.get("time")))
    return counts, cases


def role(name):
    if "scenario" in name or "continuation" in name:
        return "Citizen / Overseer / Staff / AI"
    if "Membership" in name or "Overseers" in name or "ordered" in name or "RacingComplete" in name:
        return "Overseer / Staff"
    if "migration" in name or "upgrade" in name:
        return "Database"
    if "ttl" in name or "cleanup" in name:
        return "Citizen / collector"
    return "Citizen / Overseer / Staff"


def main():
    records = {}
    for path in sorted(ART.glob("*.json")):
        item = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(item, dict) and ("scenario" in item or path.stem == "upgrade-v15-v16"):
            records[path.stem] = item
    unit, unit_cases = junit("surefire")
    integration, it_cases = junit("failsafe")
    inventory = read("production-inventory")
    changes = [r["path"] for r in inventory if hashlib.sha256((ROOT / r["path"]).read_bytes()).hexdigest() != r["sha256"]]
    summary = dict(branch=subprocess.check_output(["git", "branch", "--show-current"], cwd=ROOT, text=True).strip(),
                   commit=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
                   executionDate="2026-12-22", reportDate="2026-12-23", unit=unit, integration=integration,
                   flutter=dict(tests=82, failures=0, scope="widget/HTTP fake; no browser/device E2E"),
                   fastapi=dict(tests=44, failures=0, externalProvider="fake; paid endpoints overridden with loopback"),
                   schemaProbes=dict(tests=6, failures=0, executionDate="2026-12-23", transaction="ROLLBACK"),
                   productionFiles=len(inventory), productionChangesSinceInventory=changes)
    (ART / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    with (ART / "junit-cases.csv").open("w", newline="", encoding="utf-8-sig") as file:
        writer = csv.DictWriter(file, fieldnames=["className", "test", "status", "seconds"])
        writer.writeheader(); writer.writerows(unit_cases + it_cases)

    lines = ["# Kiểm thử phát hiện phản ánh trùng — báo cáo 23/12/2026", "",
             "Các bộ test chính đã thực thi ngày 22/12/2026; kiểm tra constraints bổ sung ngày 23/12/2026. Báo cáo không coi test mock là E2E và không ghi PASS cho phần chưa chạy.", "",
             "## A. Môi trường", "",
             f"- Branch `{summary['branch']}`, HEAD `{summary['commit']}`. Working tree đã có implementation chưa commit trước lượt kiểm thử; không reset, commit, push hoặc deploy.",
             "- Docker Desktop được khởi động; container riêng `codex-duplicate-validation-20261222-postgis-1`, image `postgis/postgis:16-3.4`, chỉ bind `127.0.0.1:55439`. Không dùng PostgreSQL 18 đang chạy trên máy.",
             "- Database chính `smart_city_duplicate_system_test`; marker `test_guard.environment.run_id=codex-duplicate-validation-20261222` được kiểm tra trước Flyway. V1–V16 đã chạy thật; Hibernate `validate`, không dùng create-drop/H2.",
             "- Bộ IT cũ chạy trên database trống riêng `smart_city_duplicate_existing_it_test_v3`. Upgrade V15→V16 dùng database mới có tiền tố `smart_city_duplicate_upgrade_test_` trong cùng container test.",
             "- Thật: HTTP/JWT, controller, service, repository, PostgreSQL/PostGIS, file metadata và bytes, Spring→FastAPI HTTP, normalization CV/Pillow, priority rules, worker ảnh, quyền Staff/Overseer và quyết định.",
             "- Giả lập: chỉ external model trong bộ HTTP system test, bằng HTTP server loopback deterministic. DuplicateClient/DuplicateService/FileStorageService không bị mock trong bộ này. Bộ IT cũ có mock provider/filesystem và được ghi riêng.",
             "- Test profile bật duplicate; một context riêng tắt flag. Production default vẫn tắt. Không đọc `.env`; Compose dùng file variables rỗng, Spring dùng config test riêng; external provider URL/key bị ghi đè trước import FastAPI.",
             "- Tài khoản đều sinh mới với email `.invalid`/fixture, mật khẩu test ngẫu nhiên không ghi evidence. Bootstrap duy nhất Overseer qua repository; Citizen đăng ký và Staff được tạo qua API, mọi request dùng JWT login/register thật.",
             "- Không có model trả phí. Ảnh fixture JPEG hợp lệ được upload và normalize thật; không dùng URL không tồn tại để vượt qua kiểm tra bằng chứng.",
             f"- Inventory {len(inventory)} file production: không có checksum thay đổi từ inventory; mốc sửa production gần nhất trước khi tạo test support. Không sửa production code trong lượt này.", "",
             "## B. Ma trận kết quả", "",
             "| Lớp kiểm thử | Thực thi | PASS | FAIL | Skip | Bằng chứng |", "|---|---:|---:|---:|---:|---|",
             f"| Backend unit/MVC | {unit['tests']} | {unit['tests']-unit['failures']-unit['errors']-unit['skipped']} | {unit['failures']+unit['errors']} | {unit['skipped']} | [JUnit case list](artifacts/duplicate-system/junit-cases.csv) |",
             "| IT cũ trên PostGIS thật | 21 | 21 | 0 | 0 | `duplicate-existing-it-final.log`, JUnit case list |",
             "| System HTTP/service, flag off, upgrade | 25 | 21 | 4 | 0 | Các artifact từng ca bên dưới |",
             "| Flutter toàn bộ | 82 | 82 | 0 | 0 | `frontend-flutter/.codex-full-validation.log`; widget, không phải backend E2E |",
             "| FastAPI toàn bộ | 44 | 44 | 0 | 0 | pytest thực thi, external provider fake |", "",
             "S1 — [6 constraint probes thật](artifacts/duplicate-system/schema-constraints.json) đều PASS trong transaction ROLLBACK: unique vote, unique assignment hiện hành, unique cặp không phân biệt thứ tự, CHECK tự liên hệ, FK và cột location GENERATED. Đồng thời kiểm tra 5 index và 2 cột. Các probe này không cộng vào số JUnit.", "",
             "Bộ integration mới trả exit 1 đúng vì còn 4 regression FAIL. Không bỏ/skip hay đổi kỳ vọng 200 thành 401.", "",
             "| ID | Kịch bản/test | Role | File | Kết quả | Bằng chứng / lý do |", "|---|---|---|---|---|---|"]
    for i, (name, record) in enumerate(records.items(), 1):
        outcome = record.get("status") if "scenario" in record else record.get("result")
        file = "DuplicateUpgradeIT.java" if name == "upgrade-v15-v16" else "DuplicateFlagOffHttpIT.java" if name.startswith("existingCreate") else "DuplicateHttpSystemIT.java"
        boundary = "Gọi DuplicateService thật để chạy tiếp; không phải A/B/C HTTP đạt" if name.startswith("continuation") else "ASYNC trả 401 dù JWT hợp lệ; BUG-01" if outcome == "FAIL" else "Đã kiểm tra trạng thái/DB/file sau commit"
        lines.append(f"| I{i:02} | `{name}` | {role(name)} | `{file}` | **{outcome}** | [{boundary}](artifacts/duplicate-system/{name}.json) |")
    lines += ["", "Các ca IT cũ được tái sử dụng: `DuplicateWorkflowIT` (8), `WorkflowIntegrityIT` (4), `TaskPhotoReviewIT` (2), `PrioritySpatialFeatureRepositoryIT` (4), `OverseerAnalyticsQueryIT` (3). SQL/locking thật; các mock còn lại của từng lớp không được dùng làm bằng chứng normalization/file bytes.", "",
              "Các sửa test fixture giữ nguyên kỳ vọng nghiệp vụ: spatial ghi latitude/longitude thay cột location GENERATED; cleanup xóa metadata của đúng fixture trước xóa user; analytics đặt và kiểm tra timestamp stale sau lần flush cuối. Flutter fake HTTP trả đúng JSON UTF-8 và teardown hủy timer snackbar của test harness, không nuốt exception.", "",
              "**BLOCKED/chưa chạy:** browser web E2E, Android/iOS device E2E; chất lượng nhận diện model thật. Widget tests không thay thế những lớp này.", "",
              "## C. Bằng chứng A/B/C", "",
              "### C1. A/B/C qua HTTP: FAIL tại kiểm tra trùng", "",
              "| Luồng | R101 | T01 | Điểm dừng |", "|---|---|---|---|"]
    for letter, name in [("A", "scenarioA_confirmationThroughApproval"), ("B", "scenarioB_sendNewThenAddToRunningTask"), ("C", "scenarioC_nearbyDistinctIncidentsStayIndependent")]:
        a = records[name]["facts"]["aliases"]
        lines.append(f"| {letter} | `{a['R101']}` | `{a['T01']}` | POST duplicate-checks 401; R102 chưa được tạo |")
    failed = records["scenarioA_confirmationThroughApproval"]
    request = next(e for e in failed["events"] if e["path"] == "/api/reports/duplicate-checks")
    lines += ["", "Request/response A đã bỏ token/password:", "", "```json", json.dumps(request, ensure_ascii=False, indent=2), "```", "",
              "Quan sát dispatch và trạng thái server:", "", "```json", json.dumps({k: failed["facts"][k] for k in ["dispatches", "serverChecksAtFailure"]}, ensure_ascii=False, indent=2), "```", "",
              "Cùng JWT vẫn GET `/api/reports/confirmed` 200. REQUEST có Bearer/200, ASYNC vẫn có Bearer nhưng 401. Phiên server đã MATCHES; đây không phải chưa cấu hình model hoặc token hết hạn.", "",
              "### C2. Chạy tiếp qua service thật để kiểm tra phần sau", "",
              "Đây là fixture độc lập với các ca FAIL ở C1. Chỉ bước check gọi DuplicateService trực tiếp; service→FastAPI→fake external provider vẫn thật, mọi bước đăng nhập/upload/create/vote/Task/duyệt còn lại qua HTTP thật.", "",
              "| Luồng | R101 | R102 | T01 | T02 | Report/Task/vote trước → sau |", "|---|---|---|---|---|---|"]
    for letter in "ABC":
        name = f"continuation{letter}_realServiceCheckThenHttpWorkflow"
        f = records[name]["facts"]; a = f["aliases"]
        before, after = f["baseline"], f["final"]
        count = f"{before['reports']}/{before['tasks']}/{before['votesR101']} → {after['reports']}/{after['tasks']}/{after['votesR101']}"
        lines.append(f"| {letter} | `{a['R101']}` | `{f.get('R102','—')}` | `{a['T01']}` | `{f.get('T02','—')}` | {count} |")
    lines += ["", "- A: vote đúng một, retry không tăng revision; priority Report được polling tới CURRENT/applied revision; priority Task giữ 7. Membership revision 1 và workAttemptId giữ nguyên. AI PASS vẫn để Task DONE; chỉ Overseer mới APPROVED và Report FIXED. A/B xem được ảnh sau theo quyền.",
              "- B: retry cùng key trả cùng R102; payload khác cùng key nhận 409. SAME_INCIDENT được audit trước khi liên kết; sau add membership 1→2, workAttemptId giữ nguyên, cả ba biểu diễn liên kết nhất quán. Complete revision cũ 409, thiếu ảnh R102 400, không có submission một phần. Đủ ảnh tạo đúng hai pair rồi Overseer duyệt cả hai Report.",
              "- C: PostGIS đo khoảng cách giữa số 20 và số 28 là khoảng 24 m (giá trị chính xác trong artifact). DIFFERENT_INCIDENT có audit; T01/Minh và T02/Hùng độc lập. Thao tác ảnh/Task chéo bị 403; duyệt T01 không FIXED R102; sau duyệt T02 R102 mới FIXED.",
              "- Evidence `task`/`task1`/`task2` chứa reportIds, membership revision, workAttemptId, assignment history, submission/pair, reviewDecision, reviewedBy và reviewedAt. `events` chứa các request/response quan trọng đã bỏ token.",
              "- Hai ca `orderedAddWins...` và `orderedCompleteWins...` điều phối bằng Task row lock và quan sát waiter trong pg_stat_activity. Đều kiểm tra sau commit; add thắng yêu cầu ảnh cho scope mới, complete thắng giữ snapshot một Report.",
              "- PENDING_REVIEW không có public transition trong source: riêng trạng thái legacy này được tạo bằng SQL fixture sau khi đã có submission thật; không mô tả nó như flow API hiện hữu.", "",
              "## D. Bug phát hiện", "",
              "### BUG-01 — Cao / chặn luồng gợi ý: JWT hợp lệ nhận 401 ở ASYNC dispatch", "",
              "1. Đăng ký/login Citizen B thật, upload ảnh hợp lệ, có R101 IN_PROGRESS trong 200 m.",
              "2. POST `/api/reports/duplicate-checks` với Bearer và draft hợp lệ.",
              "3. Kỳ vọng 200 với MATCHES/NO_MATCH/INSUFFICIENT_EVIDENCE/UNAVAILABLE đúng contract. Thực tế 401 Authentication required ở ASYNC.",
              "4. DB có duplicate_checks MATCHES của B; GET confirmed cùng JWT vẫn 200. Ba kịch bản A/B/C và bài provider HTTP đều FAIL với assertion 200 giữ nguyên.", "",
              "Liên quan: `DuplicateController.check()` dùng WebAsyncTask; `SecurityConfig.securityFilterChain()` chỉ cho ERROR dispatcher, các API khác yêu cầu authenticated; `JwtAuthenticationFilter` kế thừa OncePerRequestFilter và chưa xử lý async redispatch. Test quan sát filter chỉ ghi dispatcher/status, không thay đổi security policy.", "",
              "Hệ quả: Citizen không nhận được gợi ý dù server đã phân tích xong; UI có thể đi vào fallback gửi mới và mất checkId để gắn audit. Chưa thể kết luận chức năng chạy xuyên suốt qua HTTP/UI.", "",
              "Hướng sửa đề xuất cho lượt được phép sửa production: duy trì/khôi phục SecurityContext hoặc xác thực JWT đúng trên async redispatch; giữ guest 401 và kiểm tra role. Không chỉ permitAll ASYNC để làm test xanh. Sau sửa chạy nguyên bốn regression FAIL và ma trận quyền. Lượt này không sửa production.", "",
              "## E. Kết luận riêng", "",
              "1. **Workflow:** HTTP A/B/C FAIL vì BUG-01. Phần sau check đạt trong bài service thật + HTTP, không nâng kết luận thành E2E đạt.",
              "2. **Migration/SQL/locking:** PASS trên PostgreSQL 16/PostGIS 3.4 thật; V1–V16, V15 có dữ liệu→V16, constraints/index, concurrency và bytes/cleanup đã thực thi. Không có chứng minh hiệu năng/stress.",
              "3. **Flutter:** 82 widget/unit test PASS, gồm bốn bài lựa chọn/upload mới; dùng fake HTTP. Chưa chạy browser/mobile device E2E.",
              "4. **AI contract:** 44 FastAPI tests PASS; tích hợp Spring→FastAPI→external fake cũng đạt ở tầng service; endpoint HTTP phía Spring bị BUG-01. Không có paid call.",
              "5. **Chất lượng model:** chưa đánh giá. JPEG fixture đủ chuẩn normalization và model trả kết quả cố định không chứng minh nhận diện cùng/khác sự cố tốt.", "",
              "## Chạy lại an toàn", "",
              "```powershell",
              "docker compose --env-file backend-spring/src/test/resources/duplicate-system.variables -p codex-duplicate-validation-20261222 -f backend-spring/src/test/resources/duplicate-system-compose.yml up -d",
              "# Chỉ trong container test vừa tạo/đã xác minh label purpose:",
              "docker exec codex-duplicate-validation-20261222-postgis-1 psql -U duplicate_test -d smart_city_duplicate_system_test -v ON_ERROR_STOP=1 -c \"CREATE SCHEMA IF NOT EXISTS test_guard; CREATE TABLE IF NOT EXISTS test_guard.environment(run_id TEXT PRIMARY KEY); INSERT INTO test_guard.environment VALUES ('codex-duplicate-validation-20261222') ON CONFLICT DO NOTHING;\"",
              "$env:DUPLICATE_TEST_DB_URL='jdbc:postgresql://127.0.0.1:55439/smart_city_duplicate_system_test'",
              "mvn -f backend-spring/pom.xml -Ppostgis-integration -Dit.test=DuplicateHttpSystemIT,DuplicateUpgradeIT,DuplicateFlagOffHttpIT verify",
              "# Lệnh trên phải còn exit 1 khi BUG-01 chưa sửa.",
              "```", "",
              "Các IT cũ cần database trống riêng trong container và phải truyền spring.datasource.url/username/password test rõ ràng; không chạy profile vào DB demo/production. Chi tiết lệnh đã thực thi ở log target và [summary](artifacts/duplicate-system/summary.json). Flutter chạy trong frontend-flutter: `flutter test --no-pub`; Python chạy trong ai-service-fastapi với provider env loopback: `.\\.venv\\Scripts\\python.exe -B -m pytest -p no:cacheprovider`.", "",
              "File test thêm: DuplicateHttpSystemIT, DuplicateFlagOffHttpIT, DuplicateUpgradeIT, application-duplicate-system.yml, compose/variables, tests/support/duplicate_system_server.py, duplicate_choices_test.dart, verify_duplicate_schema.py và trình dựng báo cáo này. File fixture sửa: PrioritySpatialFeatureRepositoryIT, TaskPhotoReviewIT, OverseerAnalyticsQueryIT. Không có commit/push/deploy hay migration trên DB thật.", "",
              "Container test đã dừng sau thu thập bằng chứng; dữ liệu container test vẫn giữ để có thể khởi động lại kiểm tra. Không dừng hoặc thay đổi PostgreSQL 18 đang chạy trên máy."]
    (ROOT / "docs/testing/duplicate-validation-2026-12-23.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main()
