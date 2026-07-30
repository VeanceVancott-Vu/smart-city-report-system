# KẾ HOẠCH TRIỂN KHAI MACHINE LEARNING ĐÁNH GIÁ MỨC ĐỘ ƯU TIÊN REPORT

## 1\. Tổng quan

### 1.1. Mục tiêu

Nâng cấp chức năng đánh giá mức độ ưu tiên hiện tại từ hệ thống chấm điểm theo luật cố định `priority-lite-v1` thành hệ thống Machine Learning có khả năng:

* Tự động dự đoán mức độ ưu tiên của report.
* Trả về `priorityScore` từ 0 đến 100.
* Phân loại report thành các mức:

  * `LOW`
  * `MEDIUM`
  * `HIGH`
  * `CRITICAL`
* Trả về độ tin cậy của dự đoán.
* Giải thích các yếu tố chính ảnh hưởng đến kết quả.
* Cho phép Overseer xác nhận hoặc điều chỉnh kết quả.
* Thu thập dữ liệu xác nhận để huấn luyện lại mô hình.
* Giữ rule-based làm baseline, fallback và lớp bảo vệ an toàn.

### 1.2. Kiến trúc hiện tại

```text
Flutter Web/Mobile
        ↓
Spring Boot Backend
        ↓
PostgreSQL + PostGIS
        ↓
FastAPI AI Service
        ↓
priority-lite-v1
```

Hiện tại:

* `priorityScore` được lưu trong PostgreSQL.
* FastAPI tính điểm dựa trên:

  * Upvote.
  * Mật độ report lân cận.
  * Tín hiệu địa điểm đông người.
  * Category.
  * Từ khóa khẩn cấp trong title, description và address.
* Spring Boot là system of record.
* Flutter chỉ đọc và hiển thị điểm.
* Khi FastAPI lỗi, backend giữ điểm cũ.
* Điểm hiện tại chưa phải Machine Learning.

### 1.3. Kiến trúc mục tiêu

```text
Flutter Web/Mobile
        ↓
Spring Boot Backend
        ↓
Priority Feature Builder
        ↓
PostgreSQL + PostGIS
        ↓
FastAPI ML Service
        ↓
Machine Learning Model
        ↓
Safety Rules + Fallback
        ↓
Lưu Prediction + Audit + Human Confirmation
```

\---

# 2\. Nguyên tắc triển khai

## 2.1. Không thay Machine Learning ngay lập tức

Machine Learning chỉ có giá trị khi có:

* Dữ liệu lịch sử đủ lớn.
* Nhãn do Overseer xác nhận.
* Feature ổn định.
* Cơ chế audit.
* Quy trình đánh giá.
* Cơ chế fallback.

Nếu huấn luyện từ `priorityScore` hiện tại, mô hình chỉ học lại luật cũ.

## 2.2. Spring Boot tiếp tục là system of record

Spring Boot chịu trách nhiệm:

* Lưu report.
* Xây dựng dữ liệu nghiệp vụ.
* Tính feature PostGIS.
* Gọi FastAPI.
* Áp dụng safety rules.
* Lưu kết quả.
* Kiểm soát quyền override.
* Quyết định kết quả cuối cùng.

FastAPI không nên trực tiếp sửa dữ liệu nghiệp vụ.

## 2.3. Machine Learning không được làm hỏng luồng chính

Nếu AI lỗi:

* Citizen vẫn tạo được report.
* Upvote vẫn hoạt động.
* Dashboard vẫn mở được.
* Backend dùng điểm cũ hoặc rule fallback.
* Hệ thống ghi log lỗi để xử lý sau.

## 2.4. Luôn giữ human-in-the-loop

Đối với report `CRITICAL` hoặc dự đoán có confidence thấp:

* Overseer phải xác nhận.
* Hệ thống không tự động đưa ra quyết định cuối cùng hoàn toàn.

\---

# 3\. Giai đoạn 1 – Ổn định hệ thống rule-based hiện tại

## Mục tiêu

Loại bỏ các lỗi kiến trúc hiện tại trước khi xây dựng Machine Learning.

\---

## Bước 1. Loại bỏ việc chấm điểm khi mở Dashboard

### Thực trạng

Hiện tại Spring Boot gọi FastAPI khi Overseer gọi:

```http
GET /api/reports
```

### Hạn chế

* Dashboard phải chờ FastAPI.
* Điểm Citizen, Staff và Map có thể cũ.
* Nếu có hơn 500 report, FastAPI có thể lỗi.
* Bộ lọc Dashboard có thể làm thay đổi tập dữ liệu chấm điểm.

### Cách triển khai

Không gọi FastAPI trong API lấy danh sách.

API danh sách chỉ đọc dữ liệu đã lưu:

```text
GET /api/reports
→ Query PostgreSQL
→ ORDER BY priority\_score DESC
→ Trả response
```

### Tiêu chí hoàn thành

* `GET /api/reports` không gọi FastAPI.
* Dashboard vẫn hiển thị đúng điểm đã lưu.
* Thời gian mở Dashboard không phụ thuộc AI service.

\---

## Bước 2. Tạo PriorityScoringService trung tâm

### Cấu trúc đề xuất

```text
backend-spring/
└── src/main/java/.../priority/
    ├── PriorityScoringService.java
    ├── PriorityScoringServiceImpl.java
    ├── PriorityScoringClient.java
    ├── PriorityFeatureBuilder.java
    ├── PriorityScoreUpdater.java
    ├── PriorityFallbackService.java
    ├── PrioritySafetyRuleService.java
    ├── PriorityScoringScheduler.java
    └── dto/
        ├── PriorityScoringRequest.java
        ├── PriorityScoringResponse.java
        ├── PriorityComponentDto.java
        └── PriorityReasonDto.java
```

### Interface đề xuất

```java
public interface PriorityScoringService {

    void recalculate(Long reportId);

    void recalculateAsync(Long reportId);

    void recalculateBatch(List<Long> reportIds);
}
```

### Tiêu chí hoàn thành

* Toàn bộ logic priority đi qua một service duy nhất.
* Controller không trực tiếp gọi FastAPI.
* Service có unit test riêng.

\---

## Bước 3. Kích hoạt tính lại theo sự kiện nghiệp vụ

### Các sự kiện cần tính lại

```text
REPORT\_CREATED
REPORT\_UPDATED
REPORT\_UPVOTED
REPORT\_CATEGORY\_CHANGED
REPORT\_LOCATION\_CHANGED
REPORT\_STATUS\_CHANGED
REPORT\_MERGED
IMAGE\_ANALYSIS\_COMPLETED
```

### Luồng đề xuất

```text
Business action
    ↓
Transaction hoàn tất
    ↓
Publish event
    ↓
PriorityScoringService.recalculateAsync(reportId)
    ↓
FastAPI
    ↓
Lưu kết quả
```

### Lưu ý

Không nên gọi FastAPI trước khi transaction lưu report hoàn tất.

### Tiêu chí hoàn thành

* Create report tự động kích hoạt scoring.
* Upvote tự động kích hoạt scoring.
* Edit report tự động kích hoạt scoring.
* Không cần mở Dashboard để cập nhật điểm.

\---

## Bước 4. Thêm scheduled job

### Mục đích

Một số feature thay đổi theo thời gian dù không có thao tác mới:

* Tuổi report.
* Report tồn đọng.
* Số report lân cận.
* Trạng thái hotspot.

### Ví dụ

```java
@Scheduled(cron = "0 0 \* \* \* \*")
public void recalculateActiveReports() {
    // Chạy mỗi giờ.
}
```

### Chỉ tính lại các trạng thái

```text
SUBMITTED
UNDER\_REVIEW
ASSIGNED
IN\_PROGRESS
```

### Bỏ qua

```text
FIXED
CANCELLED
REJECTED
CLOSED
```

### Tiêu chí hoàn thành

* Job chạy định kỳ.
* Có giới hạn batch.
* Không tính lại report đã đóng.
* Có log số lượng report đã xử lý.

\---

# 4\. Giai đoạn 2 – Chuẩn hóa dữ liệu priority và audit

## Mục tiêu

Không chỉ lưu một con số `priorityScore`, mà phải lưu đủ dữ liệu để:

* Giải thích.
* Kiểm tra.
* Huấn luyện.
* So sánh model.
* Truy vết lịch sử.

\---

## Bước 5. Mở rộng bảng reports

```sql
ALTER TABLE reports
ADD COLUMN priority\_level VARCHAR(20),
ADD COLUMN priority\_confidence DOUBLE PRECISION,
ADD COLUMN priority\_model\_version VARCHAR(100),
ADD COLUMN priority\_source VARCHAR(30),
ADD COLUMN priority\_calculated\_at TIMESTAMP,
ADD COLUMN priority\_requires\_review BOOLEAN DEFAULT FALSE;
```

### Giá trị priority\_source

```text
RULE
MACHINE\_LEARNING
RULE\_FALLBACK
MANUAL
HYBRID
```

### Tiêu chí hoàn thành

* Report lưu được score, level, confidence và model version.
* Flutter không bị thay đổi contract cũ nếu chưa cần.
* Dữ liệu cũ có default hợp lệ.

\---

## Bước 6. Tạo bảng lịch sử prediction

```sql
CREATE TABLE report\_priority\_predictions (
    id BIGSERIAL PRIMARY KEY,
    report\_id BIGINT NOT NULL,

    score DOUBLE PRECISION NOT NULL,
    priority\_level VARCHAR(20) NOT NULL,
    confidence DOUBLE PRECISION,

    model\_version VARCHAR(100) NOT NULL,
    scoring\_source VARCHAR(30) NOT NULL,

    component\_scores JSONB,
    reasons JSONB,
    feature\_snapshot JSONB,

    requires\_manual\_review BOOLEAN DEFAULT FALSE,
    created\_at TIMESTAMP DEFAULT CURRENT\_TIMESTAMP
);
```

### Ví dụ component\_scores

```json
{
  "upvoteScore": 28,
  "densityScore": 17,
  "categoryTextScore": 24,
  "ageScore": 7
}
```

### Ví dụ reasons

```json
\[
  "Report has 18 confirmations",
  "High density of nearby reports",
  "High-risk category",
  "Description contains urgent keywords"
]
```

### Tiêu chí hoàn thành

* Mỗi lần scoring tạo một prediction log.
* Không ghi đè lịch sử.
* Có thể xem prediction cũ.

\---

## Bước 7. Lưu toàn bộ response từ FastAPI

### DTO đề xuất

```java
public record PriorityScoringResponse(
    double score,
    String level,
    Double confidence,
    String modelVersion,
    Map<String, Double> components,
    List<String> reasons,
    boolean requiresManualReview
) {}
```

### Tiêu chí hoàn thành

Spring lưu đầy đủ:

* `score`
* `level`
* `confidence`
* `modelVersion`
* `components`
* `reasons`
* `requiresManualReview`

\---

# 5\. Giai đoạn 3 – Sửa logic feature hiện tại

## Mục tiêu

Đảm bảo cùng một report có feature ổn định, không phụ thuộc vào batch hoặc filter Dashboard.

\---

## Bước 8. Không tính mật độ từ batch FastAPI

### Thực trạng

FastAPI tính mật độ dựa vào danh sách report nhận được.

### Hậu quả

Cùng một report có thể nhận điểm khác nhau khi:

* Dashboard lọc category.
* Dashboard lọc status.
* Batch bị cắt ở 500 report.

### Cách sửa

Spring dùng PostGIS tính feature trên dữ liệu trong database.

### Feature đề xuất

```text
nearbyReportCount300m
sameCategoryCount300m
openReportCount300m
confirmedReportCount300m
reportsLast7Days500m
```

### Query minh họa

```sql
SELECT COUNT(\*)
FROM reports nearby
WHERE nearby.id <> :reportId
  AND nearby.status NOT IN ('FIXED', 'CANCELLED')
  AND ST\_DWithin(
      nearby.location,
      :reportLocation,
      300
  );
```

### Tiêu chí hoàn thành

* Filter Dashboard không ảnh hưởng điểm.
* FastAPI nhận feature đã tính sẵn.
* Có test report trong và ngoài bán kính.

\---

## Bước 9. Loại bỏ giới hạn 500 report khỏi luồng chính

### Cách triển khai

Endpoint cho từng report:

```http
POST /internal/v1/priority/score
```

Batch endpoint chỉ dùng cho scheduled job:

```http
POST /internal/v1/priority/score-batch
```

### Batch size đề xuất

```text
50–100 report/lần
```

### Tiêu chí hoàn thành

* Không gửi toàn bộ Dashboard lên FastAPI.
* Batch được chia nhỏ.
* Dashboard không lỗi khi có trên 500 report.

\---

## Bước 10. Sử dụng createdAt

### Feature

```text
reportAgeHours
```

### Công thức rule tạm thời

```text
Dưới 24 giờ       +0
1–3 ngày          +4
3–7 ngày          +8
Trên 7 ngày      +12
```

Hoặc:

```python
age\_score = min(
    12,
    math.log1p(report\_age\_hours) \* 2
)
```

### Tiêu chí hoàn thành

* `createdAt` được dùng.
* Report cũ có thể tăng điểm.
* Weight tuổi report không quá lớn.

\---

# 6\. Giai đoạn 4 – Bảo mật và khả năng chịu lỗi

## Bước 11. Bảo vệ internal FastAPI API

### Header

```http
X-Internal-API-Key: <secret>
```

### Biến môi trường

```env
PRIORITY\_INTERNAL\_API\_KEY=...
```

### FastAPI

```python
def verify\_internal\_api\_key(
    x\_internal\_api\_key: str = Header(...)
) -> None:
    if x\_internal\_api\_key != settings.internal\_api\_key:
        raise HTTPException(status\_code=401)
```

### Tiêu chí hoàn thành

* Không hard-code key.
* Request thiếu hoặc sai key bị từ chối.
* Test 401 và request hợp lệ.

\---

## Bước 12. Timeout, retry và fallback

### Cấu hình đề xuất

```text
Connection timeout: 2–3 giây
Read timeout: 3–5 giây
Retry: tối đa 1–2 lần
```

### Fallback

```text
Nếu đã có score:
→ Giữ score gần nhất.

Nếu chưa có score:
→ Tính bằng rule fallback trong Spring.

Ghi:
priority\_source = RULE\_FALLBACK
```

### Tiêu chí hoàn thành

* AI lỗi không làm create/upvote lỗi.
* Không retry vô hạn.
* Có log fallback.

\---

# 7\. Giai đoạn 5 – Tạo nhãn thật cho Machine Learning

## Mục tiêu

Tạo ground truth do Overseer hoặc quy trình vận hành xác nhận.

\---

## Bước 13. Thêm trường nhãn

```sql
ALTER TABLE reports
ADD COLUMN confirmed\_priority\_level VARCHAR(20),
ADD COLUMN priority\_confirmed\_by BIGINT,
ADD COLUMN priority\_confirmed\_at TIMESTAMP,
ADD COLUMN priority\_override\_reason TEXT,
ADD COLUMN priority\_confirmation\_status VARCHAR(20);
```

### confirmation\_status

```text
UNREVIEWED
ACCEPTED
OVERRIDDEN
```

\---

## Bước 14. Tạo API xác nhận

```http
PUT /api/reports/{reportId}/priority/confirmation
```

### Request

```json
{
  "confirmedLevel": "CRITICAL",
  "reason": "Missing manhole cover directly in front of a school gate"
}
```

### Quy tắc

* Chỉ Overseer/Admin được xác nhận.
* Citizen và Staff không được override.
* Lý do bắt buộc nếu mức xác nhận khác mức hệ thống.

\---

## Bước 15. Thiết kế giao diện Overseer

Hiển thị:

```text
System priority: HIGH – 74/100
Confidence: 67%

Reasons:
- 12 confirmations
- High-risk category
- Near a crowded area

Confirmed priority:
\[LOW] \[MEDIUM] \[HIGH] \[CRITICAL]

Override reason:
\[................................]
```

### Tiêu chí hoàn thành

* Overseer accept hoặc override được.
* Lưu người xác nhận và thời gian.
* Có audit lịch sử.

\---

# 8\. Giai đoạn 6 – Feature snapshot

## Mục tiêu

Lưu feature tại đúng thời điểm dự đoán để:

* Tránh data leakage.
* Tái hiện prediction.
* Huấn luyện nhất quán.
* So sánh model.

\---

## Bước 16. Tạo bảng snapshot

```sql
CREATE TABLE report\_priority\_feature\_snapshots (
    id BIGSERIAL PRIMARY KEY,
    report\_id BIGINT NOT NULL,

    category VARCHAR(100),
    report\_age\_hours DOUBLE PRECISION,

    upvote\_count INTEGER,
    upvote\_rate DOUBLE PRECISION,

    nearby\_report\_count\_300m INTEGER,
    same\_category\_count\_300m INTEGER,
    open\_report\_count\_300m INTEGER,

    latitude DOUBLE PRECISION,
    longitude DOUBLE PRECISION,

    description\_length INTEGER,
    urgent\_keyword\_count INTEGER,

    location\_crowd\_signal DOUBLE PRECISION,

    hour\_of\_day INTEGER,
    day\_of\_week INTEGER,
    is\_weekend BOOLEAN,
    is\_rush\_hour BOOLEAN,

    feature\_version VARCHAR(50) NOT NULL,
    data\_source VARCHAR(30),
    created\_at TIMESTAMP DEFAULT CURRENT\_TIMESTAMP
);
```

### data\_source

```text
REAL
MANUAL\_SCENARIO
SYNTHETIC
```

\---

## Bước 17. Xây dựng PriorityFeatureBuilder

### Input

```text
Report entity
Upvote data
PostGIS queries
Time data
Text data
Image analysis result
```

### Output

```json
{
  "category": "MISSING\_MANHOLE\_COVER",
  "reportAgeHours": 72,
  "upvoteCount": 14,
  "upvoteRate": 0.19,
  "nearbyReportCount300m": 4,
  "sameCategoryCount300m": 2,
  "descriptionLength": 78,
  "urgentKeywordCount": 3,
  "hourOfDay": 7,
  "dayOfWeek": 2,
  "isWeekend": false,
  "isRushHour": true
}
```

### Tiêu chí hoàn thành

* Feature builder độc lập.
* Có unit test.
* Feature version được lưu.
* Snapshot được tạo trước hoặc cùng lúc prediction.

\---

# 9\. Giai đoạn 7 – Thu thập dataset

## Bước 18. Chạy rule-based làm baseline

Trong thời gian thu thập dữ liệu:

```text
Rule-based tạo score
        ↓
Overseer xác nhận hoặc override
        ↓
Feature snapshot được lưu
        ↓
Confirmed label được lưu
```

Không thay rule-based trong giai đoạn này.

\---

## Bước 19. Mục tiêu số lượng dữ liệu

### Demo kỹ thuật

```text
300–500 report
```

### Tương đối phù hợp

```text
1.000–3.000 report
```

### Mục tiêu phân bố ban đầu

```text
LOW:       100
MEDIUM:    200
HIGH:      150
CRITICAL:   50
```

### Lưu ý

Quan trọng hơn tổng số lượng là:

* Có đủ dữ liệu từng lớp.
* Nhãn nhất quán.
* Không quá lệch lớp.
* Không chứa duplicate giữa train và test.

\---

## Bước 20. Dữ liệu mô phỏng

Nếu thiếu dữ liệu thật:

* Tạo kịch bản thủ công.
* Tạo synthetic data có kiểm soát.
* Gắn `data\_source`.
* Không trình bày synthetic accuracy như độ chính xác vận hành thực tế.

\---

# 10\. Giai đoạn 8 – Xuất và kiểm tra dataset

## Bước 21. Tạo dataset export service

### Cách 1

Spring xuất CSV hoặc Parquet.

### Cách 2

FastAPI đọc qua internal API.

### Khuyến nghị cho đồ án

Dùng CSV:

```text
training-data/
└── priority\_training\_v1.csv
```

### Các cột tối thiểu

```text
report\_id
category
report\_age\_hours
upvote\_count
upvote\_rate
nearby\_report\_count\_300m
same\_category\_count\_300m
description\_length
urgent\_keyword\_count
hour\_of\_day
day\_of\_week
is\_weekend
is\_rush\_hour
confirmed\_priority\_level
feature\_version
data\_source
created\_at
```

\---

## Bước 22. Validate dataset

Kiểm tra:

* Missing target.
* Duplicate report.
* Feature âm bất hợp lệ.
* Khoảng cách âm.
* Upvote âm.
* Class distribution.
* Feature version không nhất quán.
* Dữ liệu xuất hiện sau thời điểm prediction.

### Không được dùng

```text
actual\_resolution\_time
task\_completion\_status
after\_photo\_score
number\_of\_days\_to\_close
final\_damage\_cost
```

Đây là data leakage nếu dự đoán tại thời điểm report mới được tạo.

\---

# 11\. Giai đoạn 9 – Xây dựng training pipeline

## Cấu trúc đề xuất

```text
ai-service-fastapi/
├── app/
│   └── priority/
├── training/
│   ├── load\_dataset.py
│   ├── validate\_dataset.py
│   ├── prepare\_features.py
│   ├── train\_logistic.py
│   ├── train\_random\_forest.py
│   ├── train\_gradient\_boosting.py
│   ├── evaluate\_models.py
│   └── export\_model.py
├── models/
│   └── priority/
│       ├── priority-logistic-v1/
│       ├── priority-rf-v1/
│       └── priority-gb-v1/
└── tests/
```

\---

## Bước 23. Xác định loại bài toán

### Classification 4 lớp

```text
LOW
MEDIUM
HIGH
CRITICAL
```

Đây là lựa chọn chính.

### Priority Score

Tính từ xác suất:

```text
LOW      = 15
MEDIUM   = 45
HIGH     = 70
CRITICAL = 95
```

```text
Priority Score =
P(LOW) × 15
+ P(MEDIUM) × 45
+ P(HIGH) × 70
+ P(CRITICAL) × 95
```

\---

## Bước 24. Tiền xử lý feature

### Numeric

* Median imputation.
* Kiểm tra outlier.
* Xử lý null.
* Chặn giá trị bất hợp lệ.

### Categorical

```python
OneHotEncoder(handle\_unknown="ignore")
```

### Boolean

```text
false → 0
true  → 1
```

### Pipeline

Dùng `ColumnTransformer` và `Pipeline` để đảm bảo training và inference dùng cùng preprocessing.

\---

## Bước 25. Huấn luyện baseline

Huấn luyện ít nhất:

```text
1. Rule-based priority-lite-v1
2. Logistic Regression
3. Random Forest
4. Gradient Boosting
```

### Khuyến nghị model đầu tiên

Random Forest vì:

* Phù hợp dữ liệu bảng.
* Không cần dataset quá lớn.
* Dễ dùng.
* Có feature importance.
* Dễ triển khai bằng scikit-learn.

\---

## Bước 26. Chia dữ liệu

Không chia hoàn toàn ngẫu nhiên.

### Time-based split

```text
70% cũ nhất → Train
15% tiếp theo → Validation
15% mới nhất → Test
```

### Duplicate group

Nếu nhiều report thuộc cùng một sự cố:

```text
duplicate\_group\_id
master\_task\_id
incident\_cluster\_id
```

Toàn bộ group phải nằm trong cùng một tập.

\---

## Bước 27. Xử lý class imbalance

### Class weight

```python
class\_weight="balanced"
```

### Oversampling

Chỉ áp dụng trên training set.

### Critical threshold

Có thể đặt threshold riêng:

```text
Nếu P(CRITICAL) >= 0.45
→ đánh dấu CRITICAL hoặc review bắt buộc
```

\---

# 12\. Giai đoạn 10 – Đánh giá model

## Bước 28. Chỉ số cần theo dõi

```text
Macro F1
Weighted F1
Precision từng lớp
Recall từng lớp
Critical Precision
Critical Recall
High-or-Critical Recall
Confusion Matrix
Calibration
```

### Chỉ số quan trọng nhất

```text
Critical Recall
```

Lý do:

* Bỏ sót report khẩn cấp nguy hiểm hơn đánh giá thừa.

\---

## Bước 29. So sánh baseline

|Model|Macro F1|Critical Recall|Override Rate|Giải thích|
|-|-:|-:|-:|-|
|priority-lite-v1|...|...|...|Cao|
|Logistic Regression|...|...|...|Cao|
|Random Forest|...|...|...|Trung bình|
|Gradient Boosting|...|...|...|Trung bình|

### Điều kiện model mới được chọn

* Macro F1 tốt hơn rule.
* Critical Recall không thấp hơn rule.
* Không có bias lớn theo category.
* Không phụ thuộc quá mức vào upvote.
* Inference ổn định.

\---

# 13\. Giai đoạn 11 – Model artifact và versioning

## Bước 30. Lưu model

```text
models/priority/priority-rf-v1/
├── model.joblib
├── metadata.json
├── metrics.json
├── feature\_schema.json
└── training\_config.json
```

### metadata.json

```json
{
  "modelVersion": "priority-rf-v1",
  "algorithm": "RandomForestClassifier",
  "featureVersion": "priority-feature-v1",
  "trainingRows": 2850,
  "classes": \[
    "LOW",
    "MEDIUM",
    "HIGH",
    "CRITICAL"
  ],
  "macroF1": 0.79,
  "criticalRecall": 0.91
}
```

\---

## Bước 31. Tạo bảng model registry

```sql
CREATE TABLE ai\_model\_versions (
    id BIGSERIAL PRIMARY KEY,
    model\_name VARCHAR(100) NOT NULL,
    model\_version VARCHAR(100) UNIQUE NOT NULL,
    feature\_version VARCHAR(100) NOT NULL,
    algorithm VARCHAR(100) NOT NULL,
    metrics\_json JSONB NOT NULL,
    trained\_at TIMESTAMP NOT NULL,
    activated\_at TIMESTAMP,
    active BOOLEAN DEFAULT FALSE
);
```

### Tiêu chí hoàn thành

* Chỉ có một active model.
* Có thể rollback model cũ.
* Model version được lưu với mỗi prediction.

\---

# 14\. Giai đoạn 12 – FastAPI Machine Learning inference

## Bước 32. Tạo endpoint

```http
POST /internal/v1/priority/predict
```

### Request

```json
{
  "reportId": 125,
  "category": "MISSING\_MANHOLE\_COVER",
  "reportAgeHours": 72,
  "upvoteCount": 14,
  "upvoteRate": 0.19,
  "nearbyReportCount300m": 4,
  "sameCategoryCount300m": 2,
  "descriptionLength": 78,
  "urgentKeywordCount": 3,
  "hourOfDay": 7,
  "dayOfWeek": 2,
  "isWeekend": false,
  "isRushHour": true
}
```

### Response

```json
{
  "reportId": 125,
  "priorityScore": 87.7,
  "priorityLevel": "CRITICAL",
  "confidence": 0.77,
  "probabilities": {
    "LOW": 0.01,
    "MEDIUM": 0.04,
    "HIGH": 0.18,
    "CRITICAL": 0.77
  },
  "topFactors": \[
    {
      "feature": "category",
      "impact": 0.24
    },
    {
      "feature": "nearbyReportCount300m",
      "impact": 0.18
    },
    {
      "feature": "upvoteCount",
      "impact": 0.13
    }
  ],
  "modelVersion": "priority-rf-v1",
  "requiresManualReview": false
}
```

\---

## Bước 33. Load model khi startup

FastAPI phải:

* Load model một lần.
* Fail startup nếu active model hỏng.
* Không load model lại mỗi request.
* Validate feature schema.
* Trả lỗi generic nếu model output malformed.

\---

# 15\. Giai đoạn 13 – Tích hợp Spring Boot với ML

## Bước 34. Xây dựng PriorityAiClient

Client cần:

* Internal API key.
* Timeout.
* Retry giới hạn.
* Parse response an toàn.
* Không log secret.
* Không log dữ liệu nhạy cảm quá mức.

\---

## Bước 35. Luồng dự đoán hoàn chỉnh

```text
Report được tạo/cập nhật/upvote
        ↓
Spring build feature
        ↓
Lưu feature snapshot
        ↓
Gọi FastAPI ML
        ↓
Nhận probabilities và confidence
        ↓
Áp dụng safety rules
        ↓
Lưu report priority
        ↓
Lưu prediction history
        ↓
Cập nhật Dashboard
```

\---

# 16\. Giai đoạn 14 – Shadow mode

## Mục tiêu

Đánh giá ML mà chưa ảnh hưởng kết quả thật.

\---

## Bước 36. Chạy song song

```text
Rule-based:
score = 76
level = HIGH

Machine Learning:
score = 89
level = CRITICAL
confidence = 0.72
```

Trong giai đoạn shadow:

* Rule-based vẫn là kết quả chính.
* ML chỉ lưu prediction.
* Overseer xác nhận.
* Hệ thống so sánh rule và ML với confirmed label.

\---

## Bước 37. Điều kiện kết thúc shadow mode

* Có đủ prediction đã xác nhận.
* ML tốt hơn rule trên test và production shadow.
* Critical Recall không giảm.
* Không có bias nghiêm trọng.
* Không có lỗi inference lớn.
* Model confidence được calibration hợp lý.

\---

# 17\. Giai đoạn 15 – Hybrid production

## Bước 38. Áp dụng safety rules

Ví dụ:

```text
Nếu category = ELECTRICAL\_HAZARD
và description có "dây điện đứt"
→ mức cuối cùng không thấp hơn HIGH
```

```text
Nếu mất nắp cống gần trường học
→ mức cuối cùng không thấp hơn HIGH
```

### Công thức

```text
finalPriority =
max(
    mlPriority,
    mandatorySafetyPriority
)
```

\---

## Bước 39. Áp dụng confidence policy

```text
confidence >= 0.75
→ Có thể dùng ML trực tiếp.

0.55 <= confidence < 0.75
→ Hiển thị cảnh báo và yêu cầu xác nhận.

confidence < 0.55
→ Rule fallback hoặc manual review.
```

\---

# 18\. Giai đoạn 16 – Giải thích kết quả

## Bước 40. Hiển thị lý do

Ví dụ:

```text
Priority Score: 91/100
Level: CRITICAL
Confidence: 81%

Main factors:
- High-risk category.
- 18 confirmations in a short period.
- Multiple nearby reports.
- Report is near a crowded location.
```

### Cách triển khai

Mức đầu:

* Feature importance.
* Rule-based explanation.
* Mapping feature thành câu mô tả.

Mức nâng cao:

* SHAP values.
* Local feature contribution.

\---

# 19\. Giai đoạn 17 – Dashboard và UI

## Overseer

Cần có:

* Sort theo priority.
* Filter theo level.
* Hiển thị score.
* Hiển thị confidence.
* Hiển thị reasons.
* Manual confirmation.
* Override reason.
* AI review queue.
* Prediction history.

## Staff

Cần có:

* Task inbox sort theo priority.
* Badge HIGH/CRITICAL.
* Không cần hiển thị toàn bộ technical factors.

## Citizen

Chỉ nên hiển thị mức đơn giản:

```text
Normal
Priority
Urgent
```

Không nên hiển thị toàn bộ logic để tránh thao túng.

\---

# 20\. Giai đoạn 18 – Monitoring

## Bước 41. Tạo prediction log

```sql
CREATE TABLE priority\_prediction\_logs (
    id BIGSERIAL PRIMARY KEY,
    report\_id BIGINT NOT NULL,
    model\_version VARCHAR(100) NOT NULL,
    feature\_version VARCHAR(100) NOT NULL,
    predicted\_score DOUBLE PRECISION NOT NULL,
    predicted\_level VARCHAR(20) NOT NULL,
    confidence DOUBLE PRECISION,
    probabilities JSONB,
    feature\_snapshot JSONB,
    manual\_review\_required BOOLEAN DEFAULT FALSE,
    created\_at TIMESTAMP DEFAULT CURRENT\_TIMESTAMP
);
```

\---

## Bước 42. Theo dõi chỉ số vận hành

```text
Prediction count
Average inference time
FastAPI error rate
Fallback rate
Override rate
Critical recall
Prediction distribution
Bias by category
Bias by area
Data drift
```

### Override Rate

```text
Override Rate =
Số prediction bị Overseer sửa
/
Tổng prediction đã xác nhận
```

\---

# 21\. Giai đoạn 19 – Retraining

## Bước 43. Điều kiện retraining

* Có thêm ít nhất 500 mẫu được xác nhận.
* Hoặc mỗi tháng.
* Hoặc override rate tăng.
* Hoặc Critical Recall giảm.
* Hoặc data drift vượt ngưỡng.

\---

## Bước 44. Quy trình retraining

```text
1. Export dataset mới.
2. Validate dữ liệu.
3. Chia train/validation/test theo thời gian.
4. Train candidate model.
5. So sánh với champion.
6. Chạy shadow mode.
7. Activate nếu tốt hơn.
8. Giữ khả năng rollback.
```

Không tự động activate model mới ngay sau training.

\---

# 22\. Giai đoạn 20 – Kiểm thử

## FastAPI tests

* Request hợp lệ.
* Thiếu feature tùy chọn.
* Category chưa từng thấy.
* Model file thiếu.
* Model output lỗi.
* Internal API key sai.
* Confidence thấp.
* Feature schema không khớp.

## Spring Boot tests

* Create report kích hoạt scoring.
* Upvote kích hoạt scoring.
* Update report kích hoạt scoring.
* AI timeout.
* AI 500.
* Malformed response.
* Fallback hoạt động.
* Safety rule nâng mức.
* Prediction được lưu.
* Dashboard không gọi AI.
* Citizen/Staff không override được.

## Integration tests

```text
Create report
→ Build feature
→ Save snapshot
→ Call FastAPI
→ Save prediction
→ Read report detail
→ Overseer confirm
→ Training data available
```

## ML tests

* Không có target null.
* Không có duplicate giữa train và test.
* Có đủ 4 lớp.
* Không có leakage.
* Critical Recall đạt ngưỡng.
* Feature schema của inference giống training.

\---

# 23\. Thứ tự triển khai thực tế

## Work Package 1 – Sửa kiến trúc scoring

```text
1. Loại bỏ scoring khỏi GET /api/reports.
2. Tạo PriorityScoringService.
3. Trigger khi create/update/upvote.
4. Thêm scheduled job.
5. Giữ fallback.
6. Viết regression test.
```

## Work Package 2 – Audit và metadata

```text
1. Lưu modelVersion.
2. Lưu level và confidence.
3. Tạo prediction history.
4. Lưu components và reasons.
5. Thêm migration.
6. Viết test.
```

## Work Package 3 – Feature PostGIS

```text
1. Tính nearby reports từ database.
2. Không phụ thuộc Dashboard filter.
3. Thêm feature thời gian.
4. Thêm feature text cơ bản.
5. Viết spatial tests.
```

## Work Package 4 – Human label

```text
1. Thêm confirmedPriorityLevel.
2. Thêm overrideReason.
3. Tạo confirmation API.
4. Tạo UI Overseer.
5. Lưu audit.
6. Kiểm tra phân quyền.
```

## Work Package 5 – Feature snapshot và dataset

```text
1. Tạo feature snapshot table.
2. Xây PriorityFeatureBuilder.
3. Tạo export script.
4. Validate dataset.
5. Đánh dấu real/synthetic data.
```

## Work Package 6 – Training pipeline

```text
1. Logistic Regression baseline.
2. Random Forest.
3. Gradient Boosting.
4. Time-based split.
5. Evaluate metrics.
6. Export model artifacts.
```

## Work Package 7 – ML inference

```text
1. FastAPI prediction endpoint.
2. Load active model.
3. Validate request.
4. Return probabilities.
5. Return confidence và modelVersion.
6. Test endpoint.
```

## Work Package 8 – Shadow mode

```text
1. Rule và ML chạy song song.
2. Lưu cả hai kết quả.
3. Overseer xác nhận.
4. So sánh model.
5. Theo dõi bias và override.
```

## Work Package 9 – Production hybrid

```text
1. Kích hoạt ML.
2. Giữ safety rules.
3. Giữ fallback.
4. Dùng confidence policy.
5. Bật monitoring.
6. Có rollback.
```

\---

# 24\. Tiêu chí hoàn thành toàn bộ chức năng

Chức năng được xem là hoàn thành khi:

1. Report mới được tự động tính priority.
2. Dashboard không gọi AI khi mở.
3. Có score, level, confidence và model version.
4. Có feature snapshot.
5. Có prediction history.
6. Có rule fallback.
7. Có safety rules.
8. Có Overseer confirmation.
9. Override được lưu làm nhãn.
10. Có training pipeline tái lập được.
11. Có Logistic Regression baseline.
12. Có Random Forest hoặc Gradient Boosting.
13. Có Macro F1 và Critical Recall.
14. Có shadow mode.
15. Có model registry.
16. Có monitoring.
17. Có retraining process.
18. Có rollback.
19. AI lỗi không làm lỗi nghiệp vụ chính.
20. Test Spring Boot và FastAPI đều pass.

\---

# 25\. Phạm vi khuyến nghị cho đồ án

## Nên triển khai đầy đủ

* Rule-based baseline.
* Trigger theo create/update/upvote.
* Scheduled recalculation.
* PostGIS feature.
* Human confirmation.
* Feature snapshot.
* Logistic Regression.
* Random Forest.
* FastAPI inference.
* Shadow mode.
* Safety rules.
* Fallback.
* Dashboard priority.
* Metrics và confusion matrix.

## Có thể để định hướng mở rộng

* Deep learning cho ảnh.
* Transformer NLP.
* Real-time traffic API.
* Online learning.
* Auto-deployment model.
* Multimodal model text + image.
* Advanced SHAP dashboard.

\---

# 26\. Đánh giá độ khó

|Thành phần|Độ khó|
|-|-:|
|Sửa kiến trúc scoring|6/10|
|Audit và prediction history|5/10|
|Feature PostGIS|6/10|
|Human labeling|6/10|
|Dataset design|8/10|
|Training Random Forest|5/10|
|FastAPI inference|5/10|
|Shadow mode|7/10|
|Monitoring và retraining|8/10|
|Toàn bộ chức năng|8/10|

Phần khó nhất không phải thuật toán Random Forest, mà là:

* Thiết kế nhãn đúng.
* Thu thập dữ liệu đủ tốt.
* Tránh data leakage.
* Giữ feature nhất quán.
* Tích hợp model an toàn.
* Đánh giá đúng lớp `CRITICAL`.

