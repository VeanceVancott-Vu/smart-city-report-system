# Smart City Report System: workflow, chức năng và Staff map

Tài liệu này tổng hợp thông tin đã được rà soát từ source code của repository. Nó mô tả kiến trúc hiện tại, các workflow chính và cách map/route map dành cho Staff hoạt động. Không có thay đổi nghiệp vụ nào được thực hiện khi tạo tài liệu này.

## 1. Kiến trúc tổng thể

```text
Flutter Web / Android
  -> HTTP REST + JWT
Spring Boot
  -> JPA/Hibernate + Flyway -> PostgreSQL + PostGIS
  -> local file storage cho ảnh upload
  -> HTTP nội bộ -> FastAPI
```

- Flutter chỉ gọi Spring Boot, không truy cập PostgreSQL trực tiếp.
- Spring Boot là system of record: authentication, authorization, reports, tasks, file metadata, workflow và persistence.
- FastAPI không ghi trực tiếp vào PostgreSQL. Nó cung cấp priority scoring, image-quality và các endpoint AI/mock nội bộ.
- Ảnh được lưu trên filesystem; PostgreSQL lưu URL và metadata audit.

## 2. Tech stack

| Tầng | Công nghệ | Vai trò |
| --- | --- | --- |
| Frontend | Flutter/Dart, Material UI | Ứng dụng web và Android theo role |
| HTTP client | `http`, `http_parser` | REST JSON và multipart upload |
| Token | `flutter_secure_storage` | Lưu JWT session |
| Map/location | `flutter_map`, `latlong2`, `geolocator`, `flutter_compass` | Bản đồ, tọa độ, GPS, hướng |
| Backend | Java 17, Spring Boot 3.3.5 | REST API, validation, nghiệp vụ |
| Security | Spring Security, BCrypt, JWT | Login email/password, phân quyền |
| Persistence | Spring Data JPA, Hibernate Spatial, Flyway | ORM, spatial query, migration |
| Database | PostgreSQL + PostGIS | Dữ liệu và tọa độ địa lý |
| AI service | Python, FastAPI, Pydantic | API nội bộ priority/image quality |
| Image processing | Pillow, OpenCV, NumPy, pillow-heif | Chuẩn hóa và kiểm tra ảnh |
| Test | JUnit/Spring Test, pytest, Flutter Test | Kiểm thử từng tầng |

Dependency manifests:

- `backend-spring/pom.xml`
- `frontend-flutter/pubspec.yaml`
- `ai-service-fastapi/requirements.txt`
- `docker-compose.yml`

## 3. Authentication và phân quyền

```text
Flutter login/register
  -> POST /api/auth/login hoặc /api/auth/register
  -> Spring kiểm tra BCrypt
  -> Spring phát JWT
  -> Flutter lưu token trong secure storage
  -> Các request tiếp theo gửi Authorization: Bearer <token>
```

Roles là `CITIZEN`, `STAFF`, `OVERSEER`.

Code chính:

- Flutter API/session: `frontend-flutter/lib/src/features/auth/data/auth_api_service.dart`, `frontend-flutter/lib/src/features/auth/data/token_storage.dart`
- UI: `frontend-flutter/lib/src/features/auth/presentation/login_screen.dart`, `frontend-flutter/lib/src/features/auth/presentation/register_screen.dart`
- Spring API/service: `backend-spring/src/main/java/com/smartcity/reports/auth/api/AuthController.java`, `backend-spring/src/main/java/com/smartcity/reports/auth/application/AuthService.java`
- JWT/security: `backend-spring/src/main/java/com/smartcity/reports/config/SecurityConfig.java`, `backend-spring/src/main/java/com/smartcity/reports/security/JwtAuthenticationFilter.java`

## 4. Citizen workflow: tạo và theo dõi report

```text
Chọn vị trí/GPS + nhập nội dung + chọn ảnh before
  -> kiểm tra chất lượng ảnh
  -> upload multipart đến Spring
  -> Spring gọi FastAPI để normalize/check
  -> Spring lưu file và metadata
  -> POST /api/reports
  -> report được lưu trạng thái SUBMITTED
```

Citizen có thể xem report theo danh sách/map/detail, sửa khi được phép, cancel, và upvote “I see this too”.

| Chức năng | Flutter | Spring Boot |
| --- | --- | --- |
| Tạo/sửa report | `features/reports/presentation/citizen_create_report_screen.dart`, `citizen_edit_report_screen.dart` | `POST/PUT /api/reports`, `report/application/ReportService.java` |
| Danh sách/detail | `citizen_report_list_screen.dart`, `citizen_report_detail_screen.dart` | `GET /api/reports`, `GET /api/reports/{id}` |
| Map/report pins | `citizen_map_screen.dart`, `citizen_report_map_picker.dart` | `GET /api/reports/map`, `report/persistence/ReportRepository.java` |
| Upvote | `features/reports/data/report_api_service.dart` | `POST/DELETE /api/reports/{id}/upvote`, `ReportUpvoteRepository.java` |
| Ảnh before | `core/files/upload_file_picker.dart`, `image_quality_api_service.dart` | `POST /api/files/report-before`, `files/application/FileStorageService.java` |

Report status: `SUBMITTED -> IN_PROGRESS -> FIXED`, hoặc `CANCELLED`.

## 5. Overseer workflow: điều phối và giám sát

Overseer có thể:

- Xem dashboard report, map và analytics.
- Tạo task, liên kết report, gán Staff.
- Review task: approve, deny để làm lại, close hoặc cancel.
- Quản lý user/staff và xem workload/profile.
- Xác nhận priority (`ACCEPT`) hoặc override (`OVERRIDE` + reason). Confirmation là audit history riêng, không thay đổi công thức priority hay tự trigger scoring lại.

Code chính:

- UI report/task: `frontend-flutter/lib/src/features/overseer/presentation/`
- Analytics: `frontend-flutter/lib/src/features/analytics/presentation/overseer_analytics_screen.dart`, `backend-spring/src/main/java/com/smartcity/reports/analytics/application/OverseerAnalyticsService.java`
- Task API/nghiệp vụ: `backend-spring/src/main/java/com/smartcity/reports/task/api/TaskController.java`, `task/application/TaskService.java`
- Priority confirmation: `backend-spring/src/main/java/com/smartcity/reports/priority/application/PriorityConfirmationService.java`
- Migration confirmation: `backend-spring/src/main/resources/db/migration/V13__add_priority_confirmations.sql`

## 6. Staff workflow: xử lý hiện trường

```text
Staff xem task được giao
  -> start task
  -> mở route map
  -> xử lý từng report, upload after photo
  -> complete task
  -> Overseer approve hoặc deny
  -> close sau khi approved
```

Task status:

```text
NEW -> ASSIGNED -> IN_PROGRESS -> PENDING_REVIEW -> APPROVED -> CLOSED
                              -> DENIED -> IN_PROGRESS
Có thể CANCELLED khi hợp lệ.
```

`TaskService.completeTask()` bắt buộc tất cả report liên kết phải có `afterPhotoUrl` trước khi hoàn thành task.

Code:

- Staff UI: `frontend-flutter/lib/src/features/tasks/presentation/staff_task_inbox_screen.dart`, `staff_task_detail_screen.dart`, `staff_report_detail_screen.dart`, `staff_complete_task_screen.dart`
- Task API client: `frontend-flutter/lib/src/features/tasks/data/task_api_service.dart`
- Upload after photo: `POST /api/reports/{id}/after-photo/upload`, `backend-spring/src/main/java/com/smartcity/reports/report/application/ReportService.java`

## 7. Priority scoring và FastAPI

- Report tạo/sửa hoặc có upvote mới sẽ phát event recalculation sau commit.
- Spring gửi batch tối đa 500 reports đến `POST /ai/priorities`.
- FastAPI tính score 0–100 theo rule: upvote, mật độ report lân cận, urgency/category và age.
- Nếu FastAPI lỗi hoặc trả dữ liệu không hợp lệ, Spring giữ stored score; nghiệp vụ report/upvote không rollback.
- Scheduler định kỳ recalculates report `SUBMITTED`.

Code:

- Event phát từ `backend-spring/src/main/java/com/smartcity/reports/report/application/ReportService.java`
- Listener/scheduler: `priority/application/PriorityScoringEventListener.java`, `PriorityRecalculationScheduler.java`
- Spring client: `priority/infrastructure/FastApiPriorityScoringClient.java`
- FastAPI: `ai-service-fastapi/app/main.py`, `ai-service-fastapi/app/services.py`, `ai-service-fastapi/app/models.py`

Các endpoint `/ai/verify-before-after` và `/ai/hotspots` hiện là mock. Priority là deterministic rule-based, chưa phải trained ML model.

## 8. Image quality workflow

```text
Flutter preflight quality check
  -> POST /api/ai/images/quality-check (Spring)
  -> Spring gọi FastAPI nội bộ
  -> Flutter upload file đến Spring
  -> Spring kiểm tra lại, normalize rồi mới lưu filesystem
```

- `CITIZEN_BEFORE`: tối thiểu 320x240.
- `STAFF_AFTER`: tối thiểu 480x360 và kiểm tra nghiêm hơn.
- Heuristic: decode/format, resolution, aspect ratio, blur, brightness, contrast, entropy, edge density, blank image, occlusion, screenshot risk.
- Kết quả: `PASS`, `WARNING`, hoặc `REJECT`.

Code:

- FastAPI: `ai-service-fastapi/app/image_quality.py`
- Spring: `backend-spring/src/main/java/com/smartcity/reports/imagequality/ImageQualityService.java`, `FastApiImageQualityClient.java`
- File storage: `backend-spring/src/main/java/com/smartcity/reports/files/application/FileStorageService.java`

## 9. Database

Các nhóm dữ liệu chính:

- `users`: user và role.
- `reports`: nội dung, trạng thái, tọa độ, ảnh URL, priority snapshot.
- `tasks`: công việc và liên kết report.
- `report_upvotes`: unique theo `(report_id, user_id)`.
- `file_metadata`: storage key, filename, MIME type, size, uploader, upload time.
- `report_priority_predictions`: lịch sử prediction.
- `report_priority_confirmations`: lịch sử accept/override từ Overseer.

Migration nằm tại `backend-spring/src/main/resources/db/migration/`, từ `V1__create_users_and_reports.sql` đến `V13__add_priority_confirmations.sql`.

## 10. Staff task map

Task map trong Staff inbox dùng để xem các task được giao và vị trí hiện tại của Staff.

```text
Staff mở task inbox
  -> GET /api/tasks?assignedToMe=true kèm JWT
  -> Spring chỉ trả task assignedStaff = current user
  -> FlutterMap render pin task
  -> GPS + compass render marker vị trí/hướng hiện tại
```

### Công nghệ

- `flutter_map`: render map.
- OpenStreetMap tiles: `https://tile.openstreetmap.org/{z}/{x}/{y}.png`.
- `latlong2`: `LatLng` và thao tác tọa độ.
- `geolocator`: quyền vị trí, GPS stream với high accuracy và `distanceFilter: 1`.
- `flutter_compass`: stream heading/la bàn.
- Spring Boot/JWT: lọc task theo Staff đang đăng nhập.

Code:

- Map UI: `frontend-flutter/lib/src/features/tasks/presentation/staff_task_inbox_screen.dart`
- GPS/compass marker: `frontend-flutter/lib/src/core/location/current_location_map_layer.dart`
- API client: `frontend-flutter/lib/src/features/tasks/data/task_api_service.dart`
- Backend visibility rule: `backend-spring/src/main/java/com/smartcity/reports/task/application/TaskService.java`

## 11. Staff route map

Route map khác với task map: nó lập thứ tự ghé các report của một task và vẽ đường xe chạy.

```text
Staff mở task detail hoặc Start task
  -> route /staff/tasks/route với taskId
  -> GET /api/tasks/{taskId}
  -> GET /api/reports/{reportId} cho các report của task
  -> xác định điểm bắt đầu
  -> sắp report theo nearest-neighbor
  -> gọi OSRM driving route
  -> render polyline, markers, khoảng cách và hướng dẫn rẽ
```

### Điểm bắt đầu

- Mặc định: tọa độ/location của task.
- Nhập `latitude,longitude`.
- Bật chế độ chọn điểm, rồi chạm vào map.
- Nhập địa chỉ text: chỉ so khớp với địa chỉ/title của task và reports đã tải. Nó không geocode một địa chỉ bất kỳ.

### Thuật toán và OSRM

1. `_buildRoutePlan()` bắt đầu từ task/custom start.
2. Từ điểm hiện tại, chọn report còn lại gần nhất bằng khoảng cách chim bay từ `latlong2.Distance`.
3. Lặp đến hết: đây là **nearest-neighbor greedy**, nhanh nhưng không đảm bảo shortest route toàn cục như TSP.
4. `OsrmRoadRouteService` gửi các waypoint đã sắp xếp đến:

```text
https://router.project-osrm.org/route/v1/driving/{lng,lat};{lng,lat}
```

OSRM trả về GeoJSON geometry để vẽ polyline, road distance, duration và maneuver steps. UI hiển thị tối đa 6 hướng dẫn rẽ.

Nếu OSRM timeout/lỗi/không có route, màn hình vẫn hiển thị đường nối thẳng theo waypoint và distance estimate; route screen không bị fail hoàn toàn.

### Lưu ý hiện trạng

- `CurrentLocationMapLayer` có trong Staff inbox task map nhưng **chưa được gắn vào** Staff route map.
- Do đó route map không tự dùng GPS làm start point; mặc định là vị trí task trừ khi Staff tự nhập/chọn điểm.
- `NominatimGeocodingService` có trong `core/location/geocoding_service.dart`, nhưng không được route map gọi. Nó được dùng ở các map Citizen/Overseer.

Code chính:

- Toàn bộ route map, order algorithm và OSRM client: `frontend-flutter/lib/src/features/tasks/presentation/staff_task_route_map_screen.dart`
- Điều hướng: `frontend-flutter/lib/src/features/tasks/presentation/staff_task_detail_screen.dart`
- App route: `frontend-flutter/lib/src/core/routing/app_routes.dart`
- API Spring: `backend-spring/src/main/java/com/smartcity/reports/task/api/TaskController.java`, `backend-spring/src/main/java/com/smartcity/reports/report/api/ReportController.java`

## 12. Entry points để đọc source

- Flutter bootstrap/routes: `frontend-flutter/lib/src/app.dart`, `frontend-flutter/lib/src/core/routing/app_routes.dart`
- Report API: `frontend-flutter/lib/src/features/reports/data/report_api_service.dart`
- Task API: `frontend-flutter/lib/src/features/tasks/data/task_api_service.dart`
- User API: `frontend-flutter/lib/src/features/users/data/user_api_service.dart`
- Spring configuration: `backend-spring/src/main/resources/application.yml`
- Hướng dẫn chạy: `README.md`, `docs/manual-test-flow.md`
