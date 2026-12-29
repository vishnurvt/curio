from dataclasses import replace
from pathlib import Path

import pytest
import torch

from curio.dataset import Warehouse
from curio.experiment import FINAL, SAMPLE_SETTINGS, World, run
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


@pytest.fixture(scope="session")
def trained(warehouse: Path):
    """The whole recipe on the made-up shop, on the processor. Shared, because it takes a while."""
    world = World.load(Warehouse(warehouse))
    small = replace(SAMPLE_SETTINGS, two_tower=replace(SAMPLE_SETTINGS.two_tower, epochs=4))
    yield world, run(world, FINAL, small, torch.device("cpu"), log=lambda *_: None)
    world.warehouse.close()
