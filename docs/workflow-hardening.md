# Sửa tính toàn vẹn workflow DACN-2

Phạm vi: quyền riêng tư Report, hủy và lịch sử, audit duyệt, priority bất đồng bộ, analytics và spatial. Giữ nguyên công thức priority và trạng thái `DONE` khi complete. Không bổ sung mô hình AI, không tự duyệt bằng AI.

## Thay đổi theo nhóm

| Nhóm | File/module | Hành vi mới |
| --- | --- | --- |
| Quyền riêng tư | `report/application/ReportMapper`, `ReportService`; `ReportResponse`, `ReportMapPinResponse` | Report ẩn danh chỉ hiện người tạo với owner/Overseer. Staff và Citizen khác nhận null. Backend vẫn kiểm tra quyền truy cập riêng. `isMine`, `canUpvote`, `canCancel` phục vụ UI. |
| Hủy Report | `ReportService`, `Report`, `ReportController`, `ReportRepository` | Khóa Report; owner/Overseer chỉ hủy `SUBMITTED` chưa gắn Task. Giữ bản ghi, ảnh, upvote và mọi lịch sử. Hủy lặp giữ audit ban đầu. Không fix trực tiếp Report thuộc Task hoặc đã hủy. |
| Hủy Task | `TaskService`, `TaskSubmissionStore`, `TaskMapper`, `TaskResponse` | Chỉ hủy NEW/ASSIGNED/IN_PROGRESS/DENIED; CANCELLED idempotent. Khóa Task trước, Report theo thứ tự UUID trong DB. Lưu lịch sử trước khi gỡ hai biểu diễn liên kết; chỉ mở lại Report hiện hành IN_PROGRESS. |
| Bảo toàn lịch sử | `TaskSubmissionStore`, `TaskSubmission`, migration V15 | Ghi quyết định, người và thời điểm theo submission. Lịch sử phân công giữ ID, tiêu đề và URL ảnh, kể cả Task bị hủy trước lần gửi đầu tiên. Cleanup xét cả lịch sử phân công và submission. Chặn xóa Task có lịch sử. |
| AI hiện có | `TaskSubmissionStore.claim`, `TaskService` | Không claim job của Task CANCELLED; claim khóa Task và pair với SKIP LOCKED. Kết quả chỉ ghi pair đúng submission/lease. Staff bắt đầu lại phải gửi ảnh mới; ảnh lịch sử vẫn giữ. |
| Priority | `Report`, `ReportService`, `DefaultPriorityScoringService`, `PriorityPredictionPersistenceService`, `PriorityScoringClient` | Thêm/bỏ vote thực sự mới phát event; khóa Report để đếm đúng. Claim ngắn trong DB, gọi FastAPI ngoài transaction; chỉ áp dụng kết quả khớp revision/token và trạng thái. Event và scheduler dùng cùng cơ chế. |
| Analytics | `AnalyticsQueryRepository`, `OverseerAnalyticsService`, `OverseerAnalyticsController` | Filter và aggregate ở SQL; attention LIMIT 30 trước tải; không hydrate toàn bộ entity. Giữ createdAt cohort, UTC bucket, duration làm tròn xuống từng phút, completedTasks, cancelled và area substring. |
| Spatial | `ReportRepository`, `PrioritySpatialFeatureService`, `FastApiPriorityScoringClient` | Một query cho mỗi batch; giới hạn candidate 500 m bằng geography; count active 300 m dùng lại count 300 m. Giữ đủ snapshot và cờ unavailable. Chưa thêm geography index vì chưa có execution plan. |
| Flutter | Model/API report, task, analytics; các màn hiển thị priority, map và detail | Bỏ phụ thuộc creatorId trong quyết định thao tác; giữ tên null an toàn. Count cập nhật ngay, điểm cũ có nhãn rõ. Poll tối đa 5 lần với backoff 1/2/4/8/16 giây; hủy timer khi dispose. Hiện lịch sử phân công/submission và audit quyết định; map analytics tải từng trang và báo rõ còn dữ liệu. |

## API

- `PATCH /api/reports/{id}/cancel` chấp nhận body tùy chọn `{"reason":"..."}` (tối đa 2.000 ký tự). Request không có body vẫn được hỗ trợ. Trả Report `CANCELLED` còn tồn tại, có `cancelledAt`/`cancelReason`.
- Report detail/list thêm `isMine`, `canUpvote`, `canCancel`, `priorityRevision`, `priorityAppliedRevision`, `priorityCalculationStatus`. Map thêm capability và trạng thái/revision; `creatorId` nullable.
- Upvote response giữ count/score, bổ sung level và metadata freshness. `CURRENT` là snapshot đã chấm, `PENDING` đang chờ, `FAILED`/`DISABLED` giữ điểm trước đó, `STALE` chưa có snapshot bảo đảm mới. Không diễn giải count mới và score cũ thành kết quả mới.
- Task detail trả đầy đủ submissions và `assignmentHistory`; list chỉ trả submission mới nhất để xếp hàng duyệt, không tải toàn bộ vòng lịch sử. `canDelete` theo dữ liệu lịch sử thực tế.
- Submission thêm `reviewDecision`, `reviewedBy`, `reviewedAt`; dữ liệu legacy chưa biết để null. ID submission hiện hành vẫn được kiểm tra khi duyệt/từ chối.
- `GET /api/analytics/overseer` giữ các phần aggregate nhưng `mapPoints` rỗng. Flutter mới gọi `GET /api/analytics/overseer/map` với cùng filter và `page`, `size` (1–200), nhận `points`, `hasMore`. Cần triển khai backend và Flutter tương thích cùng đợt.

## Migration và dữ liệu cũ

Migration mới: `V15__workflow_audit_and_priority_revision.sql`. Không sửa V1–V14.

- Thêm audit hủy Report, revision/freshness và claim scoring.
- Thêm audit quyết định vào submission, không đoán người/thời điểm duyệt cũ.
- Tạo `task_report_assignments`; các liên kết đang tồn tại được ghi nhận ở thời điểm migration với `linked_at = NULL`, `observed_at` hiện tại. Không dựng lại liên kết đã mất.
- Các score cũ khởi đầu `STALE`, scheduler hiện có sẽ chấm lại Report SUBMITTED khi dịch vụ được bật. Không đổi giá trị score hay công thức trong migration.
- Không phục hồi được mô tả đã bị ghi đè hoặc dữ liệu đã xóa trước đây.

Chỉ chạy migration trên database test riêng để xác minh trước. Không dùng database đang phục vụ demo/người dùng làm database integration test. Một số fixture integration thay đổi trigger timestamp trong transaction test và rollback cuối test.

## Chạy kiểm tra

Tại repository root, với Maven cache/dependency sẵn có:

```powershell
mvn -f backend-spring/pom.xml test
```

Nếu Maven dùng sai cache trên máy hiện tại, thêm `-Dmaven.repo.local=C:\Users\ADMIN\.m2\repository` và `-o` khi đủ dependency.

PostGIS: tạo database trống dành riêng cho test, ví dụ `smart_city_workflow_test`; cấu hình `POSTGIS_TEST_HOST`, `POSTGIS_TEST_PORT`, `POSTGIS_TEST_DATABASE`, `POSTGIS_TEST_USERNAME`, `POSTGIS_TEST_PASSWORD` qua môi trường, rồi chạy:

```powershell
mvn -f backend-spring/pom.xml -Ppostgis-integration verify
```

Profile này chạy Flyway vào database test. Không chạy lệnh với tên database production. Các IT mới gồm `WorkflowIntegrityIT`, `OverseerAnalyticsQueryIT`; mở rộng `PrioritySpatialFeatureRepositoryIT` và giữ `TaskPhotoReviewIT`.

Flutter, tại `frontend-flutter`:

```powershell
flutter analyze --no-pub
flutter test --no-pub --dart-define-from-file=config/local_web.json
flutter build web --no-pub --dart-define-from-file=config/local_web.json
```

FastAPI, tại `ai-service-fastapi`:

```powershell
.\.venv\Scripts\python.exe -B -m pytest -p no:cacheprovider
```

## Giới hạn xác minh

Kết quả kiểm tra tại workspace sau sửa:

| Kiểm tra | Kết quả |
| --- | --- |
| Maven compile và unit/MVC/service tests | 176 test đạt; các lớp IT cũng biên dịch được |
| Flutter tests | 75 test đạt |
| Flutter web release build | Thành công, artifact ở `frontend-flutter/build/web` |
| FastAPI pytest toàn bộ | 34 test đạt; 1 cảnh báo deprecation thư viện |
| Flutter analyze | Không có error; còn 4 warning và 71 info, lệnh exit 1 |
| PostGIS migration/IT, execution plan, query count thực | Chưa chạy vì Docker daemon chưa hoạt động |

Test mới: `ReportPrivacyTest` kiểm tra JSON detail/list/map theo 5 nhóm người xem, response mutation ảnh sau, hủy lặp và fix trực tiếp; `PriorityRevisionTest` kiểm tra claim trùng, kết quả đảo thứ tự và kết quả sau hủy; `WorkflowIntegrityIT` bổ sung tranh chấp hủy/phân công và 2 lượt vote đồng thời. Các golden assertion analytics cũ được chuyển sang `OverseerAnalyticsQueryIT` để kiểm tra SQL thực thay vì giả lập kết quả tổng hợp.

Các file test hiện có được cập nhật theo hợp đồng mới: `ReportServiceTest`, `ReportControllerTest`, `TaskServiceTest`, `TaskControllerTest`, `DefaultPriorityScoringServiceTest`, `TaskPhotoReviewIT`, `PrioritySpatialFeatureRepositoryIT`; Flutter thêm `workflow_contract_test.dart`, cập nhật test analytics và điều kiện cuộn đến profile Staff. Lỗi overflow tiêu đề detail và Material của SwitchListTile được sửa để giữ bộ hồi quy hoạt động.

Unit/MVC và Flutter dùng mock không thay thế kiểm thử PostgreSQL thực. Docker daemon chưa chạy trong môi trường thực hiện nên chưa chạy migration/IT PostGIS hoặc EXPLAIN ANALYZE. Không có số đo định lượng hiệu năng. Chưa xác minh dịch vụ vision thật hoặc deployment.

AI vẫn chỉ ghi assessment/mức ưu tiên duyệt. `TaskService.approveTask/denyTask` yêu cầu Overseer và quyết định cuối cùng không phụ thuộc AI hoàn tất.
