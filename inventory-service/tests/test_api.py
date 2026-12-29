"""
Tests for the Inventory Service API.

PostgreSQL and Redis are fully mocked — no external services needed.
"""
from __future__ import annotations

import sys
import os
import uuid
from contextlib import asynccontextmanager
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.engine import make_url

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


# ─── Helpers ──────────────────────────────────────────────────────────────────

def _make_menu_item(stock_quantity: int = -1, available: bool = True):
    """Build a mock MenuItem with the given stock state."""
    item = MagicMock()
    item.id = uuid.uuid4()
    item.restaurant_id = uuid.uuid4()
    item.name = "Burger"
    item.description = "Tasty burger"
    item.price = 9.99
    item.stock_quantity = stock_quantity
    item.is_unlimited = stock_quantity == -1
    item.available = available
    return item


def _make_restaurant():
    r = MagicMock()
    r.id = uuid.uuid4()
    r.name = "Test Restaurant"
    r.address = "123 Main St"
    r.phone = "+1-555-0000"
    r.cuisine_type = "American"
    r.rating = 4.5
    r.open_now = True
    return r


def _change_stock_while_locking(client, mock_session, item, new_stock: int) -> None:
    """Change the database stock as the lock is taken; only a later refresh sees it."""
    database = {"stock_quantity": item.stock_quantity}

    async def _set(*args, **kwargs):
        database["stock_quantity"] = new_stock
        return True

    async def _refresh(obj):
        obj.stock_quantity = database["stock_quantity"]
        obj.is_unlimited = database["stock_quantity"] == -1

    client.mock_redis.set.side_effect = _set
    mock_session.refresh.side_effect = _refresh


# ─── Fixtures ─────────────────────────────────────────────────────────────────

@pytest.fixture()
def mock_session():
    """Async SQLAlchemy session with sensible defaults (empty results)."""
    session = AsyncMock()
    session.get.return_value = None          # not-found by default
    session.commit = AsyncMock()

    result = MagicMock()
    result.scalars.return_value.all.return_value = []
    session.execute.return_value = result

    return session


@pytest.fixture()
def client(mock_session):
    import main  # noqa: PLC0415 — must import after sys.path insert

    async def _override_get_db():
        yield mock_session

    main.app.dependency_overrides[main.get_db] = _override_get_db

    # AsyncEngine.begin is read-only, so replace the entire engine object.
    # The lifespan does: async with engine.begin() as conn: conn.run_sync(...)
    # and at teardown: await engine.dispose()
    mock_conn = AsyncMock()
    mock_conn.run_sync = AsyncMock()

    @asynccontextmanager
    async def _mock_begin():
        yield mock_conn

    mock_engine = MagicMock()
    mock_engine.begin = _mock_begin
    mock_engine.dispose = AsyncMock()

    mock_redis = AsyncMock()
    mock_redis.set = AsyncMock(return_value=True)   # lock always acquired
    mock_redis.delete = AsyncMock()
    mock_redis.aclose = AsyncMock()

    with patch("main.engine", mock_engine), \
         patch("main.aioredis.from_url", return_value=mock_redis):
        with TestClient(main.app, raise_server_exceptions=True) as c:
            c.mock_redis = mock_redis  # type: ignore[attr-defined]
            yield c

    main.app.dependency_overrides.clear()


# ─── Settings ─────────────────────────────────────────────────────────────────

@pytest.mark.parametrize(
    ("given", "expected"),
    [
        (
            "postgresql://user:pw@db:5432/food",
            "postgresql+asyncpg://user:pw@db:5432/food",
        ),
        (
            "postgres://user:pw@db:5432/food",
            "postgresql+asyncpg://user:pw@db:5432/food",
        ),
        (
            "postgresql+asyncpg://user:pw@db:5432/food",
            "postgresql+asyncpg://user:pw@db:5432/food",
        ),
        (
            "postgresql+psycopg2://user:pw@db/food",
            "postgresql+psycopg2://user:pw@db/food",
        ),
        ("sqlite+aiosqlite:///./test.db", "sqlite+aiosqlite:///./test.db"),
        # Only the leading prefix is replaced, never text inside the password.
        (
            "postgresql://user:postgres://@db/food",
            "postgresql+asyncpg://user:postgres://@db/food",
        ),
        (
            "postgres://user:postgresql://@db/food",
            "postgresql+asyncpg://user:postgresql://@db/food",
        ),
    ],
)
def test_settings_database_url(given, expected):
    import main  # noqa: PLC0415

    assert main.Settings(database_url=given).database_url == expected


def test_settings_database_url_keeps_special_character_password():
    import main  # noqa: PLC0415

    url = main.Settings(
        database_url="postgresql://user:p%40ss%3Aw%2Frd%23!$@db:5432/food"
    ).database_url

    assert url == "postgresql+asyncpg://user:p%40ss%3Aw%2Frd%23!$@db:5432/food"
    parsed = make_url(url)
    assert parsed.password == "p@ss:w/rd#!$"
    assert parsed.host == "db"
    assert parsed.database == "food"


def test_settings_database_url_from_environment(monkeypatch):
    import main  # noqa: PLC0415

    monkeypatch.setenv("DATABASE_URL", "postgresql://user:pw@db:5432/food")

    assert main.Settings().database_url == "postgresql+asyncpg://user:pw@db:5432/food"


def test_settings_database_url_default(monkeypatch, tmp_path):
    import main  # noqa: PLC0415

    monkeypatch.delenv("DATABASE_URL", raising=False)
    monkeypatch.chdir(tmp_path)  # no .env file here

    assert main.Settings().database_url == (
        "postgresql+asyncpg://fooddelivery:changeme@localhost/fooddelivery"
    )


# ─── Health ───────────────────────────────────────────────────────────────────

def test_health(client):
    resp = client.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


# ─── Restaurants ──────────────────────────────────────────────────────────────

def test_list_restaurants_empty(client):
    resp = client.get("/restaurants")
    assert resp.status_code == 200
    assert resp.json() == []


def test_list_restaurants_returns_items(client, mock_session):
    restaurant = _make_restaurant()
    result = MagicMock()
    result.scalars.return_value.all.return_value = [restaurant]
    mock_session.execute.return_value = result

    resp = client.get("/restaurants")
    assert resp.status_code == 200
    data = resp.json()
    assert len(data) == 1
    assert data[0]["name"] == restaurant.name


def test_get_restaurant_not_found(client):
    resp = client.get(f"/restaurants/{uuid.uuid4()}")
    assert resp.status_code == 404
    assert "not found" in resp.json()["detail"].lower()


def test_get_restaurant_found(client, mock_session):
    restaurant = _make_restaurant()
    mock_session.get.return_value = restaurant

    resp = client.get(f"/restaurants/{restaurant.id}")
    assert resp.status_code == 200
    assert resp.json()["name"] == restaurant.name


# ─── Menu items ───────────────────────────────────────────────────────────────

def test_get_menu_item_not_found(client):
    resp = client.get(f"/menu-items/{uuid.uuid4()}")
    assert resp.status_code == 404


def test_get_menu_item_found(client, mock_session):
    item = _make_menu_item()
    mock_session.get.return_value = item

    resp = client.get(f"/menu-items/{item.id}")
    assert resp.status_code == 200
    assert resp.json()["name"] == item.name


def test_get_menu_empty(client, mock_session):
    result = MagicMock()
    result.scalars.return_value.all.return_value = []
    mock_session.execute.return_value = result

    resp = client.get(f"/restaurants/{uuid.uuid4()}/menu")
    assert resp.status_code == 200
    assert resp.json() == []


# ─── Stock reservation ────────────────────────────────────────────────────────

def test_reserve_invalid_quantity_rejected(client):
    """quantity < 1 must be rejected with 422."""
    resp = client.post(f"/menu-items/{uuid.uuid4()}/reserve", json={"quantity": 0})
    assert resp.status_code == 422


def test_reserve_item_not_found(client):
    resp = client.post(f"/menu-items/{uuid.uuid4()}/reserve", json={"quantity": 1})
    assert resp.status_code == 404


def test_reserve_unlimited_item_always_succeeds(client, mock_session):
    """Items with stock_quantity == -1 skip the lock and always succeed."""
    item = _make_menu_item(stock_quantity=-1)
    mock_session.get.return_value = item

    resp = client.post(f"/menu-items/{item.id}/reserve", json={"quantity": 99})
    assert resp.status_code == 200
    data = resp.json()
    assert data["reserved"] is True
    assert data["remaining"] == -1


def test_reserve_finite_stock_success(client, mock_session):
    """Successful reservation decrements the count."""
    import main  # noqa: PLC0415

    item = _make_menu_item(stock_quantity=10)
    mock_session.get.return_value = item

    # Ensure lock is acquired
    main.redis_client = client.mock_redis  # type: ignore[attr-defined]

    resp = client.post(f"/menu-items/{item.id}/reserve", json={"quantity": 3})
    assert resp.status_code == 200
    data = resp.json()
    assert data["reserved"] is True
    assert data["remaining"] == 7


def test_reserve_insufficient_stock(client, mock_session):
    """Requesting more than available must return 409."""
    import main  # noqa: PLC0415

    item = _make_menu_item(stock_quantity=2)
    mock_session.get.return_value = item

    main.redis_client = client.mock_redis  # type: ignore[attr-defined]

    resp = client.post(f"/menu-items/{item.id}/reserve", json={"quantity": 5})
    assert resp.status_code == 409
    assert "insufficient" in resp.json()["detail"].lower()


def test_reserve_honours_stock_sold_while_waiting_for_lock(client, mock_session):
    item = _make_menu_item(stock_quantity=1)
    mock_session.get.return_value = item
    _change_stock_while_locking(client, mock_session, item, new_stock=0)

    resp = client.post(f"/menu-items/{item.id}/reserve", json={"quantity": 1})

    assert resp.status_code == 409
    assert resp.json()["detail"] == "Insufficient stock: available=0, requested=1"
    mock_session.execute.assert_not_awaited()
    mock_session.commit.assert_not_awaited()
    client.mock_redis.delete.assert_awaited_once_with(f"lock:stock:{item.id}")


def test_reserve_computes_remaining_from_stock_read_after_lock(client, mock_session):
    item = _make_menu_item(stock_quantity=10)
    mock_session.get.return_value = item
    _change_stock_while_locking(client, mock_session, item, new_stock=4)

    resp = client.post(f"/menu-items/{item.id}/reserve", json={"quantity": 3})

    assert resp.status_code == 200
    assert resp.json() == {"reserved": True, "remaining": 1}


def test_reserve_last_item_is_sold_only_once(client, mock_session):
    first = _make_menu_item(stock_quantity=1)
    second = _make_menu_item(stock_quantity=1)  # loaded before the first commit
    second.id = first.id
    mock_session.get.side_effect = [first, second]
    database = {"stock_quantity": 1}

    async def _refresh(obj):
        obj.stock_quantity = database["stock_quantity"]

    async def _commit():
        database["stock_quantity"] = 0

    mock_session.refresh.side_effect = _refresh
    mock_session.commit.side_effect = _commit

    first_resp = client.post(f"/menu-items/{first.id}/reserve", json={"quantity": 1})
    second_resp = client.post(f"/menu-items/{first.id}/reserve", json={"quantity": 1})

    assert first_resp.status_code == 200
    assert first_resp.json() == {"reserved": True, "remaining": 0}
    assert second_resp.status_code == 409


def test_reserve_item_turned_unlimited_while_waiting(client, mock_session):
    item = _make_menu_item(stock_quantity=5)
    mock_session.get.return_value = item
    _change_stock_while_locking(client, mock_session, item, new_stock=-1)

    resp = client.post(f"/menu-items/{item.id}/reserve", json={"quantity": 1})

    assert resp.status_code == 200
    assert resp.json() == {"reserved": True, "remaining": -1}
    mock_session.execute.assert_not_awaited()
    mock_session.commit.assert_not_awaited()
    client.mock_redis.delete.assert_awaited_once_with(f"lock:stock:{item.id}")


@pytest.mark.parametrize("action", ["reserve", "release"])
def test_unlimited_item_skips_lock_and_reread(client, mock_session, action):
    item = _make_menu_item(stock_quantity=-1)
    mock_session.get.return_value = item

    resp = client.post(f"/menu-items/{item.id}/{action}", json={"quantity": 1})

    assert resp.status_code == 200
    assert resp.json()["remaining"] == -1
    client.mock_redis.set.assert_not_awaited()
    mock_session.refresh.assert_not_awaited()


@pytest.mark.parametrize("action", ["reserve", "release"])
def test_failed_reread_releases_lock(client, mock_session, action):
    item = _make_menu_item(stock_quantity=5)
    mock_session.get.return_value = item
    mock_session.refresh.side_effect = RuntimeError("database unavailable")

    with pytest.raises(RuntimeError, match="database unavailable"):
        client.post(f"/menu-items/{item.id}/{action}", json={"quantity": 1})

    mock_session.commit.assert_not_awaited()
    client.mock_redis.delete.assert_awaited_once_with(f"lock:stock:{item.id}")


@pytest.mark.parametrize("action", ["reserve", "release"])
def test_lock_unavailable_returns_503(client, mock_session, monkeypatch, action):
    import main  # noqa: PLC0415

    monkeypatch.setattr(main, "LOCK_RETRY_INTERVAL", 0)
    item = _make_menu_item(stock_quantity=5)
    mock_session.get.return_value = item
    client.mock_redis.set.return_value = None

    resp = client.post(f"/menu-items/{item.id}/{action}", json={"quantity": 1})

    assert resp.status_code == 503
    assert resp.json()["detail"] == "Could not acquire stock lock — try again"
    mock_session.refresh.assert_not_awaited()
    mock_session.execute.assert_not_awaited()


# ─── Stock release ────────────────────────────────────────────────────────────

def test_release_item_not_found(client):
    resp = client.post(f"/menu-items/{uuid.uuid4()}/release", json={"quantity": 1})
    assert resp.status_code == 404


def test_release_unlimited_item(client, mock_session):
    item = _make_menu_item(stock_quantity=-1)
    mock_session.get.return_value = item

    resp = client.post(f"/menu-items/{item.id}/release", json={"quantity": 5})
    assert resp.status_code == 200
    assert resp.json()["remaining"] == -1


def test_release_finite_stock(client, mock_session):
    """Released units should be added back."""
    import main  # noqa: PLC0415

    item = _make_menu_item(stock_quantity=5)
    mock_session.get.return_value = item

    main.redis_client = client.mock_redis  # type: ignore[attr-defined]

    resp = client.post(f"/menu-items/{item.id}/release", json={"quantity": 3})
    assert resp.status_code == 200
    data = resp.json()
    assert data["released"] is True
    assert data["remaining"] == 8


def test_release_adds_to_stock_read_after_lock(client, mock_session):
    item = _make_menu_item(stock_quantity=5)
    mock_session.get.return_value = item
    _change_stock_while_locking(client, mock_session, item, new_stock=2)

    resp = client.post(f"/menu-items/{item.id}/release", json={"quantity": 3})

    assert resp.status_code == 200
    assert resp.json() == {"released": True, "remaining": 5}
    client.mock_redis.delete.assert_awaited_once_with(f"lock:stock:{item.id}")


def test_release_item_turned_unlimited_while_waiting(client, mock_session):
    item = _make_menu_item(stock_quantity=5)
    mock_session.get.return_value = item
    _change_stock_while_locking(client, mock_session, item, new_stock=-1)

    resp = client.post(f"/menu-items/{item.id}/release", json={"quantity": 3})

    assert resp.status_code == 200
    assert resp.json() == {"released": True, "remaining": -1}
    mock_session.execute.assert_not_awaited()
    mock_session.commit.assert_not_awaited()
    client.mock_redis.delete.assert_awaited_once_with(f"lock:stock:{item.id}")
