import io

from PIL import Image
from pillow_heif import register_heif_opener
from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)
register_heif_opener()


def _image_bytes(size=(900, 700), noise=True):
    image = Image.effect_noise(size, 80) if noise else Image.new("RGB", size, "white")
    output = io.BytesIO(); image.convert("RGB").save(output, format="JPEG")
    return output.getvalue()


def _post(data, name="street.jpg", context="CITIZEN_BEFORE"):
    return client.post("/internal/v1/image-quality/analyze", files={"file": (name, data, "image/jpeg")}, data={"context": context})


def test_accepts_detailed_image():
    response = _post(_image_bytes())
    assert response.status_code == 200
    assert response.json()["decision"] in {"PASS", "WARNING"}


def test_rejects_empty_image():
    response = _post(b"")
    assert response.status_code == 200
    assert response.json()["primaryIssue"] == "EMPTY_IMAGE_FILE"


def test_rejects_small_image():
    response = _post(_image_bytes((300, 200)))
    assert response.json()["decision"] == "REJECT"
    assert "IMAGE_RESOLUTION_TOO_LOW" in [item["code"] for item in response.json()["issues"]]


def test_accepts_new_citizen_minimum_resolution():
    response = _post(_image_bytes((320, 240)))
    assert response.json()["decision"] in {"PASS", "WARNING"}


def test_accepts_new_staff_minimum_resolution():
    response = _post(_image_bytes((480, 360)), context="STAFF_AFTER")
    assert response.json()["decision"] in {"PASS", "WARNING"}


def test_rejects_uniform_image():
    response = _post(_image_bytes(noise=False))
    assert response.json()["decision"] == "REJECT"


def _heif_bytes(size=(900, 700)):
    output = io.BytesIO()
    Image.effect_noise(size, 80).convert("RGB").save(output, format="HEIF")
    return output.getvalue()


def test_heif_normalizes_without_filename_or_declared_mime():
    response = client.post(
        "/internal/v1/images/normalize-and-check",
        files={"file": ("image", _heif_bytes(), "application/octet-stream")},
        data={"context": "CITIZEN_BEFORE", "original_filename": ""},
    )
    assert response.status_code == 200
    assert response.headers["content-type"].startswith("multipart/mixed")
    assert b"Content-Type: image/jpeg" in response.content
    boundary = response.headers["content-type"].split("boundary=", 1)[1].encode()
    jpeg = response.content.split(b"Content-Type: image/jpeg", 1)[1].split(b"\r\n\r\n", 1)[1].split(b"\r\n--" + boundary, 1)[0]
    decoded = Image.open(io.BytesIO(jpeg)); decoded.load()
    assert decoded.format == "JPEG"
    assert decoded.mode == "RGB"
    assert decoded.size == (900, 700)


def test_fake_heif_is_rejected_without_jpeg_part():
    response = client.post("/internal/v1/images/normalize-and-check", files={"file": ("fake.heic", b"not-heif", "application/octet-stream")}, data={"context": "CITIZEN_BEFORE"})
    assert response.status_code == 422
    assert b"image/jpeg" not in response.content
