import asyncio

from fastapi.testclient import TestClient

from medra.images import ImageFinder
from medra.server import create_app
from medra.settings import Settings

from tests.test_web import FakeProvider, image


def settings(tmp_path, **kw):
    return Settings(image_find_cache_dir=tmp_path, **kw)


def app_with(tmp_path, provider, **kw):
    s = settings(tmp_path, **kw)
    return create_app(s, finder=ImageFinder(s, provider)), provider


def test_it_returns_the_first_picture(tmp_path):
    app, _ = app_with(tmp_path, FakeProvider(images=[image(1), image(2)]))
    body = TestClient(app).get("/image", params={"q": "Alfama Lisbon"}).json()
    assert body == {"image_url": "https://cdn.example/1.jpg", "thumbnail_url": "https://t.example/1.jpg", "source_url": "https://shop.example/1"}


def test_nothing_found_is_404(tmp_path):
    app, _ = app_with(tmp_path, FakeProvider(images=[]))
    assert TestClient(app).get("/image", params={"q": "zzzz qqqq"}).status_code == 404


def test_http_pictures_are_left_out(tmp_path):
    insecure = {"title": "x", "image": "http://cdn.example/a.jpg", "url": "https://s.example"}
    app, _ = app_with(tmp_path, FakeProvider(images=[insecure, image(2)]))
    assert TestClient(app).get("/image", params={"q": "thing"}).json()["image_url"] == "https://cdn.example/2.jpg"


def test_the_query_is_cleaned_and_capped(tmp_path):
    app, provider = app_with(tmp_path, FakeProvider(images=[image(1)]), image_find_max_query_chars=10)
    TestClient(app).get("/image", params={"q": "  a   very\nlong   query indeed "})
    assert provider.asked[0][1] == "a very lon"


def test_a_short_query_or_a_bad_ratio_is_400(tmp_path):
    app, provider = app_with(tmp_path, FakeProvider(images=[image(1)]))
    client = TestClient(app)
    assert client.get("/image", params={"q": " a "}).status_code == 400
    assert client.get("/image", params={"q": "ok", "ratio": "tall"}).status_code == 400
    assert provider.asked == []


def test_the_ratio_prefers_a_picture_of_that_shape(tmp_path):
    tall = image(1, width=600, height=900)
    wide = image(2, width=1600, height=900)
    app, provider = app_with(tmp_path, FakeProvider(images=[tall, wide]))
    client = TestClient(app)
    assert client.get("/image", params={"q": "tower", "ratio": "wide"}).json()["image_url"].endswith("/2.jpg")
    assert client.get("/image", params={"q": "tower", "ratio": "cover"}).json()["image_url"].endswith("/1.jpg")
    assert len(provider.asked) == 1  # the same search serves both shapes


def test_a_repeat_comes_from_the_cache_and_misses_are_remembered(tmp_path):
    app, provider = app_with(tmp_path, FakeProvider(images=[image(1)]))
    client = TestClient(app)
    client.get("/image", params={"q": "Tower"})
    client.get("/image", params={"q": "tower  "})
    assert len(provider.asked) == 1
    app, empty = app_with(tmp_path, FakeProvider(images=[]))
    client = TestClient(app)
    client.get("/image", params={"q": "nothing here"})
    client.get("/image", params={"q": "nothing here"})
    assert len(empty.asked) == 1


def test_the_disk_cache_survives_a_restart(tmp_path):
    app, _ = app_with(tmp_path, FakeProvider(images=[image(1)]))
    TestClient(app).get("/image", params={"q": "Tower"})
    app, again = app_with(tmp_path, FakeProvider(images=[image(9)]))
    assert TestClient(app).get("/image", params={"q": "Tower"}).json()["image_url"].endswith("/1.jpg")
    assert again.asked == []


def test_an_old_entry_is_searched_again(tmp_path):
    now = [1000.0]
    s = settings(tmp_path, image_find_cache_ttl_seconds=60)
    provider = FakeProvider(images=[image(1)])
    finder = ImageFinder(s, provider, clock=lambda: now[0])
    asyncio.run(finder.find("tower"))
    now[0] += 30
    asyncio.run(finder.find("tower"))
    now[0] += 40
    asyncio.run(finder.find("tower"))
    assert len(provider.asked) == 2


def test_the_cache_can_be_turned_off(tmp_path):
    app, provider = app_with(tmp_path, FakeProvider(images=[image(1)]), image_find_cache_enabled=False)
    client = TestClient(app)
    client.get("/image", params={"q": "tower"})
    client.get("/image", params={"q": "tower"})
    assert len(provider.asked) == 2
    assert not list(tmp_path.iterdir())


def test_the_cache_keeps_at_most_the_configured_entries(tmp_path):
    s = settings(tmp_path, image_find_cache_max_entries=2)
    finder = ImageFinder(s, FakeProvider(images=[image(1)]))
    for q in ("one", "two", "three"):
        asyncio.run(finder.find(q))
    assert len(finder.memory) == 2


def test_over_the_rate_limit_is_429_and_cache_hits_do_not_count(tmp_path):
    app, _ = app_with(tmp_path, FakeProvider(images=[image(1)]), image_find_rate_per_minute=2)
    client = TestClient(app)
    for q in ("a1", "a1", "a1", "b2"):
        assert client.get("/image", params={"q": q}).status_code == 200
    limited = client.get("/image", params={"q": "c3"})
    assert limited.status_code == 429 and int(limited.headers["retry-after"]) > 0


def test_a_failing_provider_is_502_and_is_not_remembered(tmp_path):
    app, provider = app_with(tmp_path, FakeProvider(error=RuntimeError("secret detail")))
    client = TestClient(app)
    response = client.get("/image", params={"q": "tower"})
    assert response.status_code == 502 and "secret" not in response.text
    client.get("/image", params={"q": "tower"})
    assert len(provider.asked) == 2


def test_a_slow_provider_is_504(tmp_path):
    class Slow(FakeProvider):
        async def images(self, query, max_results):
            await asyncio.sleep(1)
            return []

    app, _ = app_with(tmp_path, Slow(), image_find_timeout_seconds=0.05)
    assert TestClient(app).get("/image", params={"q": "tower"}).status_code == 504


def test_it_can_be_turned_off(tmp_path):
    s = settings(tmp_path, image_find_enabled=False)
    assert TestClient(create_app(s)).get("/image", params={"q": "tower"}).status_code == 404


def test_it_needs_the_token_like_chat(tmp_path):
    s = settings(tmp_path, auth_token="secret")
    client = TestClient(create_app(s, finder=ImageFinder(s, FakeProvider(images=[image(1)]))))
    assert client.get("/image", params={"q": "tower"}).status_code == 401
    assert client.get("/image", params={"q": "tower"}, headers={"Authorization": "Bearer secret"}).status_code == 200
