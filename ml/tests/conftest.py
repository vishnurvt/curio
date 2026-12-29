from pathlib import Path

import pytest

from curio.prepare import open_warehouse, prepare
from curio.synth import make_raw


@pytest.fixture(scope="session")
def raw_dir(tmp_path_factory: pytest.TempPathFactory) -> Path:
    target = tmp_path_factory.mktemp("raw")
    make_raw(target)
    return target


@pytest.fixture(scope="session")
def warehouse(raw_dir: Path, tmp_path_factory: pytest.TempPathFactory) -> Path:
    path = tmp_path_factory.mktemp("warehouse") / "curio.duckdb"
    prepare(raw_dir, path)
    return path


@pytest.fixture
def con(warehouse: Path):
    connection = open_warehouse(warehouse)
    yield connection
    connection.close()
