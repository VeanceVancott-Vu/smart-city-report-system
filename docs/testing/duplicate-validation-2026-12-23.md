# Kiểm thử phát hiện phản ánh trùng — báo cáo 23/12/2026

Các bộ test chính đã thực thi ngày 22/12/2026; kiểm tra constraints bổ sung ngày 23/12/2026. Báo cáo không coi test mock là E2E và không ghi PASS cho phần chưa chạy.

## A. Môi trường

- Branch `tuanluc/feature`, HEAD `a6f5f7d23897135d015c67a2544ba1501ed75e1c`. Working tree đã có implementation chưa commit trước lượt kiểm thử; không reset, commit, push hoặc deploy.
- Docker Desktop được khởi động; container riêng `codex-duplicate-validation-20261222-postgis-1`, image `postgis/postgis:16-3.4`, chỉ bind `127.0.0.1:55439`. Không dùng PostgreSQL 18 đang chạy trên máy.
- Database chính `smart_city_duplicate_system_test`; marker `test_guard.environment.run_id=codex-duplicate-validation-20261222` được kiểm tra trước Flyway. V1–V16 đã chạy thật; Hibernate `validate`, không dùng create-drop/H2.
- Bộ IT cũ chạy trên database trống riêng `smart_city_duplicate_existing_it_test_v3`. Upgrade V15→V16 dùng database mới có tiền tố `smart_city_duplicate_upgrade_test_` trong cùng container test.
- Thật: HTTP/JWT, controller, service, repository, PostgreSQL/PostGIS, file metadata và bytes, Spring→FastAPI HTTP, normalization CV/Pillow, priority rules, worker ảnh, quyền Staff/Overseer và quyết định.
- Giả lập: chỉ external model trong bộ HTTP system test, bằng HTTP server loopback deterministic. DuplicateClient/DuplicateService/FileStorageService không bị mock trong bộ này. Bộ IT cũ có mock provider/filesystem và được ghi riêng.
- Test profile bật duplicate; một context riêng tắt flag. Production default vẫn tắt. Không đọc `.env`; Compose dùng file variables rỗng, Spring dùng config test riêng; external provider URL/key bị ghi đè trước import FastAPI.
- Tài khoản đều sinh mới với email `.invalid`/fixture, mật khẩu test ngẫu nhiên không ghi evidence. Bootstrap duy nhất Overseer qua repository; Citizen đăng ký và Staff được tạo qua API, mọi request dùng JWT login/register thật.
- Không có model trả phí. Ảnh fixture JPEG hợp lệ được upload và normalize thật; không dùng URL không tồn tại để vượt qua kiểm tra bằng chứng.
- Inventory 231 file production: không có checksum thay đổi từ inventory; mốc sửa production gần nhất trước khi tạo test support. Không sửa production code trong lượt này.

## B. Ma trận kết quả

| Lớp kiểm thử | Thực thi | PASS | FAIL | Skip | Bằng chứng |
|---|---:|---:|---:|---:|---|
| Backend unit/MVC | 181 | 181 | 0 | 0 | [JUnit case list](artifacts/duplicate-system/junit-cases.csv) |
| IT cũ trên PostGIS thật | 21 | 21 | 0 | 0 | `duplicate-existing-it-final.log`, JUnit case list |
| System HTTP/service, flag off, upgrade | 25 | 21 | 4 | 0 | Các artifact từng ca bên dưới |
| Flutter toàn bộ | 82 | 82 | 0 | 0 | `frontend-flutter/.codex-full-validation.log`; widget, không phải backend E2E |
| FastAPI toàn bộ | 44 | 44 | 0 | 0 | pytest thực thi, external provider fake |

S1 — [6 constraint probes thật](artifacts/duplicate-system/schema-constraints.json) đều PASS trong transaction ROLLBACK: unique vote, unique assignment hiện hành, unique cặp không phân biệt thứ tự, CHECK tự liên hệ, FK và cột location GENERATED. Đồng thời kiểm tra 5 index và 2 cột. Các probe này không cộng vào số JUnit.

Bộ integration mới trả exit 1 đúng vì còn 4 regression FAIL. Không bỏ/skip hay đổi kỳ vọng 200 thành 401.

| ID | Kịch bản/test | Role | File | Kết quả | Bằng chứng / lý do |
|---|---|---|---|---|---|
| I01 | `addingPreviouslyCancelledWorkRequiresNewPhotoAndPreservesHistory` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/addingPreviouslyCancelledWorkRequiresNewPhotoAndPreservesHistory.json) |
| I02 | `addRacingCompletePreservesCommittedScopeAndSnapshot` | Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/addRacingCompletePreservesCommittedScopeAndSnapshot.json) |
| I03 | `anonymousPublicMapAndAfterImageRespectActualWorkflow` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/anonymousPublicMapAndAfterImageRespectActualWorkflow.json) |
| I04 | `cleanupRacingHttpCreateDoesNotLoseRealImage` | Citizen / collector | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/cleanupRacingHttpCreateDoesNotLoseRealImage.json) |
| I05 | `concurrentConfirmationsCommitOneVote` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/concurrentConfirmationsCommitOneVote.json) |
| I06 | `concurrentMembershipReplacementRejectsStaleForm` | Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/concurrentMembershipReplacementRejectsStaleForm.json) |
| I07 | `concurrentOverseersCannotAttachOneReportToTwoTasks` | Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/concurrentOverseersCannotAttachOneReportToTwoTasks.json) |
| I08 | `continuationA_realServiceCheckThenHttpWorkflow` | Citizen / Overseer / Staff / AI | `DuplicateHttpSystemIT.java` | **PASS** | [Gọi DuplicateService thật để chạy tiếp; không phải A/B/C HTTP đạt](artifacts/duplicate-system/continuationA_realServiceCheckThenHttpWorkflow.json) |
| I09 | `continuationB_realServiceCheckThenHttpWorkflow` | Citizen / Overseer / Staff / AI | `DuplicateHttpSystemIT.java` | **PASS** | [Gọi DuplicateService thật để chạy tiếp; không phải A/B/C HTTP đạt](artifacts/duplicate-system/continuationB_realServiceCheckThenHttpWorkflow.json) |
| I10 | `continuationC_realServiceCheckThenHttpWorkflow` | Citizen / Overseer / Staff / AI | `DuplicateHttpSystemIT.java` | **PASS** | [Gọi DuplicateService thật để chạy tiếp; không phải A/B/C HTTP đạt](artifacts/duplicate-system/continuationC_realServiceCheckThenHttpWorkflow.json) |
| I11 | `continuationProviderStatesAndRealPhotoPermissions` | Citizen / Overseer / Staff / AI | `DuplicateHttpSystemIT.java` | **PASS** | [Gọi DuplicateService thật để chạy tiếp; không phải A/B/C HTTP đạt](artifacts/duplicate-system/continuationProviderStatesAndRealPhotoPermissions.json) |
| I12 | `denialPreservesOldSnapshotAndNeedsNewEvidence` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/denialPreservesOldSnapshotAndNeedsNewEvidence.json) |
| I13 | `deniedTaskAcceptsAdditionOnlyAfterStaffStartsRework` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/deniedTaskAcceptsAdditionOnlyAfterStaffStartsRework.json) |
| I14 | `existingCreateAndPhotoRightsWorkWithDuplicateFlagOff` | Citizen / Overseer / Staff | `DuplicateFlagOffHttpIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/existingCreateAndPhotoRightsWorkWithDuplicateFlagOff.json) |
| I15 | `forbiddenTaskStatesKeepNewReportSeparateAndSnapshotsUnchanged` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/forbiddenTaskStatesKeepNewReportSeparateAndSnapshotsUnchanged.json) |
| I16 | `migrationAndSchemaAreReal` | Database | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/migrationAndSchemaAreReal.json) |
| I17 | `orderedAddWinsThenCompleteRejectsOldScope` | Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/orderedAddWinsThenCompleteRejectsOldScope.json) |
| I18 | `orderedCompleteWinsThenAddCannotChangeSnapshot` | Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/orderedCompleteWinsThenAddCannotChangeSnapshot.json) |
| I19 | `providerStatesAndPhotoAccessRemainDistinct` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **FAIL** | [ASYNC trả 401 dù JWT hợp lệ; BUG-01](artifacts/duplicate-system/providerStatesAndPhotoAccessRemainDistinct.json) |
| I20 | `scenarioA_confirmationThroughApproval` | Citizen / Overseer / Staff / AI | `DuplicateHttpSystemIT.java` | **FAIL** | [ASYNC trả 401 dù JWT hợp lệ; BUG-01](artifacts/duplicate-system/scenarioA_confirmationThroughApproval.json) |
| I21 | `scenarioB_sendNewThenAddToRunningTask` | Citizen / Overseer / Staff / AI | `DuplicateHttpSystemIT.java` | **FAIL** | [ASYNC trả 401 dù JWT hợp lệ; BUG-01](artifacts/duplicate-system/scenarioB_sendNewThenAddToRunningTask.json) |
| I22 | `scenarioC_nearbyDistinctIncidentsStayIndependent` | Citizen / Overseer / Staff / AI | `DuplicateHttpSystemIT.java` | **FAIL** | [ASYNC trả 401 dù JWT hợp lệ; BUG-01](artifacts/duplicate-system/scenarioC_nearbyDistinctIncidentsStayIndependent.json) |
| I23 | `sessionsBindActualDraftAndExpiryDoesNotBlockFreshReports` | Citizen / Overseer / Staff | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/sessionsBindActualDraftAndExpiryDoesNotBlockFreshReports.json) |
| I24 | `ttlDeletesOnlyUnreferencedRealFilesAndKeepsLiveSessions` | Citizen / collector | `DuplicateHttpSystemIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/ttlDeletesOnlyUnreferencedRealFilesAndKeepsLiveSessions.json) |
| I25 | `upgrade-v15-v16` | Database | `DuplicateUpgradeIT.java` | **PASS** | [Đã kiểm tra trạng thái/DB/file sau commit](artifacts/duplicate-system/upgrade-v15-v16.json) |

Các ca IT cũ được tái sử dụng: `DuplicateWorkflowIT` (8), `WorkflowIntegrityIT` (4), `TaskPhotoReviewIT` (2), `PrioritySpatialFeatureRepositoryIT` (4), `OverseerAnalyticsQueryIT` (3). SQL/locking thật; các mock còn lại của từng lớp không được dùng làm bằng chứng normalization/file bytes.

Các sửa test fixture giữ nguyên kỳ vọng nghiệp vụ: spatial ghi latitude/longitude thay cột location GENERATED; cleanup xóa metadata của đúng fixture trước xóa user; analytics đặt và kiểm tra timestamp stale sau lần flush cuối. Flutter fake HTTP trả đúng JSON UTF-8 và teardown hủy timer snackbar của test harness, không nuốt exception.

**BLOCKED/chưa chạy:** browser web E2E, Android/iOS device E2E; chất lượng nhận diện model thật. Widget tests không thay thế những lớp này.

## C. Bằng chứng A/B/C

### C1. A/B/C qua HTTP: FAIL tại kiểm tra trùng

| Luồng | R101 | T01 | Điểm dừng |
|---|---|---|---|
| A | `b7c485ae-2946-4f0b-b583-2265f6b0c3b9` | `fde73f8c-e90d-43d8-9f0d-b5fa07c85d38` | POST duplicate-checks 401; R102 chưa được tạo |
| B | `9b725673-e074-40e4-bad3-96bbb028bf01` | `bcf801a7-af20-401b-a655-9702abc2bb47` | POST duplicate-checks 401; R102 chưa được tạo |
| C | `41e66c1c-e430-4496-95a9-655726691a51` | `b8f73eee-16b0-4f2d-b4c0-ec1a5636fa9b` | POST duplicate-checks 401; R102 chưa được tạo |

Request/response A đã bỏ token/password:

```json
{
  "request": {
    "draft": {
      "title": "b2a19aa5 draft B",
      "description": "Mặt đường có hố sâu, gây nguy hiểm cho xe máy",
      "category": "ROAD_DAMAGE",
      "latitude": 16.46,
      "longitude": 108.2022,
      "addressText": "20 Nguyễn Huệ",
      "beforePhotoUrl": "/uploads/report-before/86f55d05-64ca-4cf7-b6f1-a2b3d4a42655.jpg",
      "anonymous": true
    },
    "draftRevision": 1
  },
  "status": 401,
  "path": "/api/reports/duplicate-checks",
  "actor": "67e5c30a-04fc-4885-8f77-5b8c0d81fa5a",
  "method": "POST",
  "response": {
    "status": 401,
    "message": "Authentication required",
    "errors": {}
  }
}
```

Quan sát dispatch và trạng thái server:

```json
{
  "dispatches": [
    {
      "dispatch": "REQUEST",
      "hasBearer": true,
      "status": 200
    },
    {
      "dispatch": "ASYNC",
      "hasBearer": true,
      "status": 401
    }
  ],
  "serverChecksAtFailure": [
    {
      "id": "efee6f35-d527-49f2-a7be-b58e87cd5856",
      "user_id": "67e5c30a-04fc-4885-8f77-5b8c0d81fa5a",
      "status": "MATCHES",
      "draft_revision": 1,
      "result": "{\"model\": \"deterministic-test-duplicate\", \"status\": \"MATCHES\", \"matches\": [{\"id\": \"b7c485ae-2946-4f0b-b583-2265f6b0c3b9\", \"reason\": \"Fixture: cung mot o ga truoc so 20\"}], \"promptVersion\": \"duplicate-text-v1\"}"
    }
  ]
}
```

Cùng JWT vẫn GET `/api/reports/confirmed` 200. REQUEST có Bearer/200, ASYNC vẫn có Bearer nhưng 401. Phiên server đã MATCHES; đây không phải chưa cấu hình model hoặc token hết hạn.

### C2. Chạy tiếp qua service thật để kiểm tra phần sau

Đây là fixture độc lập với các ca FAIL ở C1. Chỉ bước check gọi DuplicateService trực tiếp; service→FastAPI→fake external provider vẫn thật, mọi bước đăng nhập/upload/create/vote/Task/duyệt còn lại qua HTTP thật.

| Luồng | R101 | R102 | T01 | T02 | Report/Task/vote trước → sau |
|---|---|---|---|---|---|
| A | `99f4e1c0-9643-46a6-9aea-cd0076a736a0` | `—` | `ae79d3e7-b83b-43df-8a89-b470b16c1977` | `—` | 1/1/0 → 1/1/1 |
| B | `7dfe0d02-89ad-4030-af67-f4f845846657` | `ded1d834-ba27-4729-b3bc-3feff5c5519d` | `1cb901ae-6453-43fd-859d-afe149a799c2` | `—` | 1/1/0 → 2/1/0 |
| C | `4bc900f0-81d3-484d-9db5-f3224081744e` | `fc439aba-b726-43f7-8dd2-278c7abe1ce4` | `cee4d30e-9dfd-4a1a-824f-4ba7c32e7f40` | `6177838d-9bbf-4ea5-bbd6-adafbf53e235` | 1/1/0 → 2/2/0 |

- A: vote đúng một, retry không tăng revision; priority Report được polling tới CURRENT/applied revision; priority Task giữ 7. Membership revision 1 và workAttemptId giữ nguyên. AI PASS vẫn để Task DONE; chỉ Overseer mới APPROVED và Report FIXED. A/B xem được ảnh sau theo quyền.
- B: retry cùng key trả cùng R102; payload khác cùng key nhận 409. SAME_INCIDENT được audit trước khi liên kết; sau add membership 1→2, workAttemptId giữ nguyên, cả ba biểu diễn liên kết nhất quán. Complete revision cũ 409, thiếu ảnh R102 400, không có submission một phần. Đủ ảnh tạo đúng hai pair rồi Overseer duyệt cả hai Report.
- C: PostGIS đo khoảng cách giữa số 20 và số 28 là khoảng 24 m (giá trị chính xác trong artifact). DIFFERENT_INCIDENT có audit; T01/Minh và T02/Hùng độc lập. Thao tác ảnh/Task chéo bị 403; duyệt T01 không FIXED R102; sau duyệt T02 R102 mới FIXED.
- Evidence `task`/`task1`/`task2` chứa reportIds, membership revision, workAttemptId, assignment history, submission/pair, reviewDecision, reviewedBy và reviewedAt. `events` chứa các request/response quan trọng đã bỏ token.
- Hai ca `orderedAddWins...` và `orderedCompleteWins...` điều phối bằng Task row lock và quan sát waiter trong pg_stat_activity. Đều kiểm tra sau commit; add thắng yêu cầu ảnh cho scope mới, complete thắng giữ snapshot một Report.
- PENDING_REVIEW không có public transition trong source: riêng trạng thái legacy này được tạo bằng SQL fixture sau khi đã có submission thật; không mô tả nó như flow API hiện hữu.

## D. Bug phát hiện

### BUG-01 — Cao / chặn luồng gợi ý: JWT hợp lệ nhận 401 ở ASYNC dispatch

1. Đăng ký/login Citizen B thật, upload ảnh hợp lệ, có R101 IN_PROGRESS trong 200 m.
2. POST `/api/reports/duplicate-checks` với Bearer và draft hợp lệ.
3. Kỳ vọng 200 với MATCHES/NO_MATCH/INSUFFICIENT_EVIDENCE/UNAVAILABLE đúng contract. Thực tế 401 Authentication required ở ASYNC.
4. DB có duplicate_checks MATCHES của B; GET confirmed cùng JWT vẫn 200. Ba kịch bản A/B/C và bài provider HTTP đều FAIL với assertion 200 giữ nguyên.

Liên quan: `DuplicateController.check()` dùng WebAsyncTask; `SecurityConfig.securityFilterChain()` chỉ cho ERROR dispatcher, các API khác yêu cầu authenticated; `JwtAuthenticationFilter` kế thừa OncePerRequestFilter và chưa xử lý async redispatch. Test quan sát filter chỉ ghi dispatcher/status, không thay đổi security policy.

Hệ quả: Citizen không nhận được gợi ý dù server đã phân tích xong; UI có thể đi vào fallback gửi mới và mất checkId để gắn audit. Chưa thể kết luận chức năng chạy xuyên suốt qua HTTP/UI.

Hướng sửa đề xuất cho lượt được phép sửa production: duy trì/khôi phục SecurityContext hoặc xác thực JWT đúng trên async redispatch; giữ guest 401 và kiểm tra role. Không chỉ permitAll ASYNC để làm test xanh. Sau sửa chạy nguyên bốn regression FAIL và ma trận quyền. Lượt này không sửa production.

## E. Kết luận riêng

1. **Workflow:** HTTP A/B/C FAIL vì BUG-01. Phần sau check đạt trong bài service thật + HTTP, không nâng kết luận thành E2E đạt.
2. **Migration/SQL/locking:** PASS trên PostgreSQL 16/PostGIS 3.4 thật; V1–V16, V15 có dữ liệu→V16, constraints/index, concurrency và bytes/cleanup đã thực thi. Không có chứng minh hiệu năng/stress.
3. **Flutter:** 82 widget/unit test PASS, gồm bốn bài lựa chọn/upload mới; dùng fake HTTP. Chưa chạy browser/mobile device E2E.
4. **AI contract:** 44 FastAPI tests PASS; tích hợp Spring→FastAPI→external fake cũng đạt ở tầng service; endpoint HTTP phía Spring bị BUG-01. Không có paid call.
5. **Chất lượng model:** chưa đánh giá. JPEG fixture đủ chuẩn normalization và model trả kết quả cố định không chứng minh nhận diện cùng/khác sự cố tốt.

## Chạy lại an toàn

```powershell
docker compose --env-file backend-spring/src/test/resources/duplicate-system.variables -p codex-duplicate-validation-20261222 -f backend-spring/src/test/resources/duplicate-system-compose.yml up -d
# Chỉ trong container test vừa tạo/đã xác minh label purpose:
docker exec codex-duplicate-validation-20261222-postgis-1 psql -U duplicate_test -d smart_city_duplicate_system_test -v ON_ERROR_STOP=1 -c "CREATE SCHEMA IF NOT EXISTS test_guard; CREATE TABLE IF NOT EXISTS test_guard.environment(run_id TEXT PRIMARY KEY); INSERT INTO test_guard.environment VALUES ('codex-duplicate-validation-20261222') ON CONFLICT DO NOTHING;"
$env:DUPLICATE_TEST_DB_URL='jdbc:postgresql://127.0.0.1:55439/smart_city_duplicate_system_test'
mvn -f backend-spring/pom.xml -Ppostgis-integration -Dit.test=DuplicateHttpSystemIT,DuplicateUpgradeIT,DuplicateFlagOffHttpIT verify
# Lệnh trên phải còn exit 1 khi BUG-01 chưa sửa.
```

Các IT cũ cần database trống riêng trong container và phải truyền spring.datasource.url/username/password test rõ ràng; không chạy profile vào DB demo/production. Chi tiết lệnh đã thực thi ở log target và [summary](artifacts/duplicate-system/summary.json). Flutter chạy trong frontend-flutter: `flutter test --no-pub`; Python chạy trong ai-service-fastapi với provider env loopback: `.\.venv\Scripts\python.exe -B -m pytest -p no:cacheprovider`.

File test thêm: DuplicateHttpSystemIT, DuplicateFlagOffHttpIT, DuplicateUpgradeIT, application-duplicate-system.yml, compose/variables, tests/support/duplicate_system_server.py, duplicate_choices_test.dart, verify_duplicate_schema.py và trình dựng báo cáo này. File fixture sửa: PrioritySpatialFeatureRepositoryIT, TaskPhotoReviewIT, OverseerAnalyticsQueryIT. Không có commit/push/deploy hay migration trên DB thật.

Container test đã dừng sau thu thập bằng chứng; dữ liệu container test vẫn giữ để có thể khởi động lại kiểm tra. Không dừng hoặc thay đổi PostgreSQL 18 đang chạy trên máy.
