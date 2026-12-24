# Phát hiện phản ánh nghi trùng

## Phạm vi và cách bật

Chức năng mặc định **tắt**. Không có model/provider nào được gọi nếu cờ tắt.
Spring Boot vẫn là nguồn dữ liệu, quyền truy cập và quyết định nghiệp vụ. FastAPI chỉ trả gợi ý văn bản.
Không có AI so sánh ảnh, embedding store, guest, offline sync hoặc push notification.

Sau khi xác minh V16 trên database test riêng và review thay đổi, cấu hình tiến trình Spring:

| Biến | Mặc định |
|---|---|
| `AI_DUPLICATE_ENABLED` | `false` |
| `AI_DUPLICATE_RADIUS_METERS` | `200` |
| `AI_DUPLICATE_MAX_CANDIDATES` | `20` |
| `AI_DUPLICATE_DISPLAY_LIMIT` | `3` |
| `AI_DUPLICATE_DEADLINE` | `10s`, tối đa 10 giây |
| `AI_DUPLICATE_SESSION_TTL` | `15m` |
| `DRAFT_FILE_TTL` | `24h` |
| `AI_SERVICE_BASE_URL` | `http://127.0.0.1:8000` |
| `AI_INTERNAL_API_KEY` | cấp qua môi trường của hai dịch vụ |

FastAPI dùng riêng `AI_DUPLICATE_API_URL` (Chat Completions URL), `AI_DUPLICATE_MODEL`,
`AI_DUPLICATE_API_KEY`. Không tái sử dụng hoặc sửa prompt before/after.
Các giá trị trên là cấu hình thử nghiệm, chưa chứng minh độ chính xác, chi phí hoặc hiệu năng.

### Bật trên máy local

Trong `.env` ở thư mục gốc, đặt `AI_DUPLICATE_ENABLED=true` và điền
`AI_DUPLICATE_API_URL`, `AI_DUPLICATE_MODEL`, `AI_DUPLICATE_API_KEY`.
Có thể dùng cùng provider/model/key đã cấu hình cho `AI_VISION_*`, nhưng cần
điền rõ các biến `AI_DUPLICATE_*`; hai chức năng không tự lấy cấu hình của nhau.
Không đưa key thật vào `.env.example` hoặc Git.

Khởi động lại cả hai dịch vụ sau khi sửa `.env`:

```powershell
# Terminal 1, từ thư mục gốc
cd ai-service-fastapi
.\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8000 --env-file ../.env

# Terminal 2, từ thư mục gốc
mvn -f backend-spring/pom.xml spring-boot:run "-Dspring-boot.run.profiles=local"
```

Đăng nhập Citizen rồi gọi `GET /api/reports/duplicate-capabilities` với Bearer
token; kết quả phải là `{"enabled":true}`. Đây chỉ xác nhận cờ bật, chưa chứng
minh provider trả kết quả thành công.

Trên Flutter, tạo phản ánh mới gần một phản ánh còn `SUBMITTED` hoặc
`IN_PROGRESS` rồi bấm **Gửi**. Hệ thống chỉ kiểm tra nghi trùng lúc gửi, không
kiểm tra ngay khi chọn ảnh. Nếu có gợi ý, Citizen chọn **Tôi cũng thấy** hoặc
**Đây là sự cố khác**. Nếu provider lỗi/thiếu bằng chứng, giao diện hiển thị
thông báo tương ứng và cho phép tiếp tục tạo mới. Nếu cờ tắt, giao diện bỏ qua
kiểm tra và không hiện hộp thoại nghi trùng. Chức năng này đối chiếu văn bản,
không so sánh ảnh Citizen tải lên.

Kiểm thử liên quan (từ thư mục gốc):

```powershell
cd ai-service-fastapi
.\.venv\Scripts\python.exe -B -m pytest -p no:cacheprovider tests/test_duplicate_review.py
cd ..
mvn -f backend-spring/pom.xml "-Dtest=DuplicateClientTest" test
```

Kiểm tra local ngày 24/12/2026: 10 bài FastAPI và 2 bài Java client đạt.
Sau khi khởi động lại, capability trả `enabled=true`; gọi model thật qua
FastAPI trả `MATCHES` cho ví dụ cùng ổ gà và `NO_MATCH` cho ví dụ ổ gà khác.
Gọi `POST /api/reports/duplicate-checks` qua Spring với tài khoản Citizen
và ảnh trước đã có của tài khoản trả HTTP 200, `MATCHES`, 2 gợi ý.
Lần kiểm tra này tạo phiên kiểm tra nghi trùng, không tạo Report/Task hoặc
thêm upvote. Các mẫu thử trên chưa chứng minh độ chính xác tổng thể của model
và chưa thay thế kiểm tra thao tác trên trình duyệt/điện thoại.

Để tắt, đặt `AI_DUPLICATE_ENABLED=false` rồi khởi động lại Spring. Không cần xóa schema/audit.
Flutter đọc capability khi gửi; không cần feature flag build riêng. Quyền ảnh, public DTO,
confirmation và membership revision vẫn có hiệu lực khi nghi trùng tắt.

## Hành vi Citizen

Form giữ title, description, category, latitude, longitude, addressText, beforePhotoUrl, anonymous.
Sau validation mới kiểm tra; không tạo Report nháp và không gọi theo từng ký tự.
Phiên kiểm tra lưu user, nội dung JSON chuẩn hóa và revision, TTL 15 phút.
Flutter kiểm tra cả generation và nội dung; kết quả cũ không được dùng kể cả đã đổi rồi đổi lại nội dung.

SQL xét SUBMITTED/IN_PROGRESS, khoảng cách geography theo mét, ưu tiên danh mục nhưng không loại
danh mục khác; không có giới hạn tuổi Report còn mở. SQL lấy tối đa maxCandidates+1 để biết bị giới hạn.
Provider chỉ nhận title/description/category và ngữ cảnh ứng viên: ID, trạng thái, khoảng cách, thời gian.
Không gửi ảnh, URL ảnh, creator, Staff, email hoặc audit.

Các trạng thái: DISABLED, NO_CANDIDATES, MATCHES, NO_MATCH, INSUFFICIENT_EVIDENCE, UNAVAILABLE.
`truncated=true` báo còn ứng viên ngoài giới hạn. Không diễn giải điểm model thành xác suất;
contract hiện không có trường score. ID ngoài tập ứng viên và output không nhất quán bị từ chối.
Deadline response bao phủ xử lý bất đồng bộ ở controller; HTTP provider có timeout riêng, không retry tự động.
Không giữ transaction/row lock trong lúc chờ provider.

“Tôi cũng thấy” chỉ POST upvote. SUBMITTED/IN_PROGRESS được xác nhận, trừ chính Report của mình.
POST lặp giữ vote; không dùng toggle; không tạo Report/Task hoặc đổi trạng thái.
Chỉ tái sử dụng pipeline priority Report hiện có, không đổi công thức hoặc priority Task.
Trạng thái đóng/hủy được kiểm tra lại dưới khóa và trả 409.

“Đây là sự cố khác” tạo Report theo API cũ, không vote ứng viên. Backend chỉ gắn audit từ phiên
thuộc user, còn hạn và khớp đúng nội dung. Phiên hết hạn/sai nội dung/sai chủ bị bỏ qua khi tạo mới,
không chặn gửi và không gắn audit không hợp lệ. Audit hợp lệ được sao chép bền vững theo vòng đời Report.
Quan hệ nghi trùng được tạo từ kết quả server, không từ danh sách/điểm client gửi lên.

Danh sách “Đã xác nhận” phân trang 50 bản ghi, tiếp tục trả kết quả cuối FIXED/CANCELLED cho người đã vote.
DTO công khai không chứa creator, Staff, audit hoặc thông tin xác nhận/override priority.
Ảnh sau chỉ xuất hiện trong DTO công khai khi Report FIXED; ảnh sau đang chờ xử lý/duyệt không trở thành ảnh công khai.
Citizen không được đọc Task. Anonymous vẫn là tài khoản đăng nhập có cờ ẩn danh, không phải guest.

## API và tương thích

| API | Contract chính |
|---|---|
| GET `/api/reports/duplicate-capabilities` | `enabled` |
| POST `/api/reports/duplicate-checks` | `{draft: <create fields>, draftRevision: number}` |
| GET `/api/reports/public/{id}` | DTO công khai; Report mở hoặc owner/người đã xác nhận |
| GET `/api/reports/confirmed?page=0` | DTO công khai, bao gồm kết quả cuối |
| POST `/api/reports/{id}/upvote` | thêm xác nhận idempotent; DELETE vẫn là thao tác bỏ vote riêng |
| POST `/api/reports` | thêm body `checkId?`, `requestKey?` |
| GET/POST `/api/reports/duplicate-relations` | danh sách phân trang / tạo đối chiếu thủ công `{reportId,candidateId}` |
| GET `/api/reports/duplicate-relations/{id}` | relation, history, checks |
| POST `/api/reports/duplicate-relations/{id}/decisions` | `{expectedRevision,decision,reason}`; chỉ Overseer |
| POST `/api/tasks/{id}/reports` | `{reportIds,expectedMembershipRevision}`; chỉ thêm, chỉ Overseer |
| PUT `/api/tasks/{id}` | thay toàn bộ reportIds cần `expectedMembershipRevision` |
| PATCH `/api/tasks/{id}/complete` | cần `expectedMembershipRevision`, giữ `workAttemptId` hiện có |

`requestKey` là UUID cho **một ý định gửi**, được giữ nguyên khi retry sau lỗi mạng.
Hai request cùng user/key/nội dung trả cùng Report sau commit. Dùng lại key với nội dung khác trả 409.
Hai key khác nhau vẫn được tạo hai Report có nội dung giống nhau. Không dùng nội dung để tự chặn tạo mới.
Không thêm header nên không cần mở CORS header mới.

Client tạo Report cũ thiếu key vẫn được hỗ trợ, nhưng không có bảo đảm retry idempotent.
Client sửa membership/complete cũ thiếu revision nhận 409 và phải cập nhật/tải lại; không lấy revision hiện tại thay thế.
DTO public thay response chi tiết cho Citizen không phải owner; client không được yêu cầu thông tin creator từ DTO đó.

## Overseer và Staff

Kết luận SAME_INCIDENT, DIFFERENT_INCIDENT, RECURRENCE, GROUPED_WORK có lịch sử actor/time/reason.
Mỗi quyết định cần revision; giao diện cũ nhận 409. GROUPED_WORK là tổ chức nhiều sự cố xử lý chung,
không có nghĩa cùng sự cố. Không suy ra quan hệ từ task_reports hoặc bảng xác nhận priority.
Overseer có thể tạo cặp thủ công để ghi nhận tái diễn ngay cả khi AI không gợi ý.

Quyết định và liên kết Task là hai thao tác, có kết quả riêng. Task NEW/ASSIGNED hỗ trợ luồng hiện có;
endpoint thêm hỗ trợ cả IN_PROGRESS. DENIED phải được Staff start lại trước khi thêm.
Không thêm vào DONE/PENDING_REVIEW/APPROVED/CLOSED/CANCELLED; không tự mở lại Task, FIXED Report mới
hoặc chuyển Report từ Task khác. Report mới và quan hệ đối chiếu được giữ để xử lý bổ sung.

Task lock trước, Report lock theo UUID như workflow hiện có. Membership revision độc lập với priorityRevision/workAttemptId.
Liên kết giữ cả linked_task_id, task_reports, assignment history; không gỡ qua endpoint thêm.
Ảnh sau của assignment trước bị xóa khỏi tham chiếu hiện hành khi liên kết mới; snapshot cũ không bị sửa.
Ảnh sau mới phải thuộc assigned Staff, đúng loại, tồn tại và được upload sau cả thời điểm start lẫn linked_at.
Complete kiểm tra revision và ảnh của toàn bộ membership dưới cùng Task lock.
Add thắng thì complete từ phạm vi cũ nhận 409; complete thắng thì add bị từ chối vì Task đã DONE.
Không đổi workAttemptId khi thêm Report. Staff tải lại sẽ thấy danh sách Report mới.
AI vẫn chỉ đánh giá; Overseer duyệt/từ chối bằng submission hiện hành, kể cả AI pending/failed/disabled.

## Quyền ảnh và cleanup

Đọc file phải qua FileAccessService: chủ ảnh nháp; người có quyền trên Report công khai;
owner/người đã xác nhận khi Report kết thúc; assigned Staff/Overseer theo hồ sơ và lịch sử liên quan.
Biết URL hoặc đã đăng nhập không đủ để đọc ảnh nháp/lịch sử của người khác.
Ảnh có thể xem công khai không đồng nghĩa được gắn vào Report: create/thay ảnh trước cần chủ upload.
Worker AI giữ đường load nội bộ, không dùng endpoint download của Citizen.
Response download dùng no-store để tránh giữ cache sau khi quyền thay đổi.

Cleanup server chạy theo giờ, theo batch 100, không phụ thuộc Flutter dispose.
File quá TTL chỉ được thu hồi khi không có Report, submission, assignment history hoặc phiên kiểm tra còn hạn tham chiếu.
Metadata FOR UPDATE/SKIP LOCKED đồng bộ với validation lúc attach/create. Sau commit thu hồi metadata,
hàng đợi file_deletion_jobs xóa bytes; lỗi đĩa giữ job để retry. Không xóa bytes trước commit.
Ảnh lịch sử vẫn giữ theo hồ sơ. File hết hạn trước khi create phải upload lại, không được gắn URL đã mất.

Lỗi nghi trùng cho phép gửi nếu ảnh hợp lệ. Lỗi upload/normalize giữ draft để retry;
**không có normalization dự phòng trong thay đổi này**, không tuyên bố chịu được toàn bộ FastAPI outage.

## Migration và kiểm thử

V16 bổ sung membership revision, partial GiST geography cho Report mở, phiên kiểm tra,
idempotency request, audit bền vững, cặp đối chiếu unique không phân biệt thứ tự,
lịch sử quyết định và hàng đợi xóa file. Không sửa V1–V15.

Chỉ dùng database PostGIS test riêng với POSTGIS_TEST_*; không dùng database demo/production.

```powershell
mvn -f backend-spring/pom.xml test
mvn -f backend-spring/pom.xml -Ppostgis-integration verify
```

Trong frontend-flutter: `flutter analyze --no-pub`, `flutter test --no-pub`.
Trong ai-service-fastapi: `.\.venv\Scripts\python.exe -B -m pytest -p no:cacheprovider`.

DuplicateWorkflowIT dùng SQL/locking thật nhưng mock provider và filesystem. Nó không chứng minh
chất lượng model, chi phí, độ trễ production hoặc hiệu năng spatial. Các test hai thao tác đồng thời
là kiểm tra tính nhất quán, không phải stress test.
Đánh giá model thật cần bộ dữ liệu tiếng Việt có nhãn cùng/khác/tái diễn/không đủ bằng chứng,
tách theo sự cố/khu vực/thời gian; đo recall ứng viên và precision/recall top-k riêng.
Không gọi model có phí trong các test tự động.
