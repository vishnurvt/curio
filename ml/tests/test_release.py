import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import numpy as np
import onnxruntime as ort
import pytest
import torch

from curio.cli import main
from curio.history import HISTORY_LENGTH
from curio.models.ranker import FEATURES
from curio.models.two_tower import log_ages
from curio.registry import EngineRefused, activate, ask_engine, live_release, record_run, register
from curio.release import (
    STAGES,
    build_releases,
    draw_pattern,
    parts_of,
    slug,
    write_catalogue,
)
from curio.results import report, summarise


@pytest.fixture(scope="module")
def built(trained, tmp_path_factory):
    world, result = trained
    folder = tmp_path_factory.mktemp("releases")
    build_releases(parts_of(world, result), folder, summarise(result)["methods"], {"data": "test"})
    write_catalogue(world.warehouse, result.snapshot, folder)
    return folder


def test_exported_models_match_the_trained_ones(trained, built):
    _, result = trained
    rng = np.random.default_rng(2)
    release = built / STAGES[-1].version

    features = rng.normal(size=(137, len(FEATURES))).astype(np.float32) * 3
    session = ort.InferenceSession(release / "ranker.onnx")
    (exported,) = session.run(None, {"features": features})
    with torch.no_grad():
        trained_scores = result.ranker.eval()(torch.from_numpy(features)).numpy()
    np.testing.assert_allclose(exported, trained_scores, atol=1e-4)

    session = ort.InferenceSession(release / "visitor_tower.onnx")
    dim = result.settings.two_tower.dim
    for used in (1, 3, HISTORY_LENGTH):
        vectors = rng.normal(size=(1, HISTORY_LENGTH, dim)).astype(np.float32)
        strengths = np.zeros((1, HISTORY_LENGTH), np.int64)
        strengths[0, :used] = rng.integers(1, 7, used)
        ages = log_ages(torch.from_numpy(rng.integers(0, 10**6, (1, HISTORY_LENGTH)))).numpy()
        ages = ages.astype(np.float32)
        given = {"vectors": vectors, "strengths": strengths, "log_ages": ages}
        (exported,) = session.run(None, given)
        with torch.no_grad():
            inputs = [torch.from_numpy(value) for value in given.values()]
            direct = result.tower.visitor.eval()(*inputs).numpy()
        np.testing.assert_allclose(exported, direct, atol=1e-5)


def test_releases_hold_what_their_stage_needs(built):
    for stage in STAGES:
        folder = built / stage.version
        manifest = json.loads((folder / "manifest.json").read_text("utf-8"))
        assert manifest["version"] == stage.version
        assert set(manifest["files"]) == {p.name for p in folder.iterdir()} - {"manifest.json"}
        assert ("visitor_tower.onnx" in manifest["files"]) == stage.two_tower
        assert ("ranker.onnx" in manifest["files"]) == stage.ranker
        assert ("related_index.npy" in manifest["files"]) == stage.collaborative
        assert manifest["scores"]["recall@10"]["value"] > 0
        levels = ["POPULAR", "RELATED", "MATCHED", "RANKED"]
        reached = 1 + stage.collaborative + stage.two_tower + stage.ranker
        assert list(manifest["levelScores"]) == levels[:reached]
        assert ("pattern" in manifest) == stage.two_tower
        ids = np.load(folder / "ids.npy")
        assert (np.diff(ids) > 0).all(), "the engine searches these in order"
    assert not list(built.glob(".*")), "no drafts left behind"


def test_every_release_has_the_same_listings_as_the_shop(built):
    rows = (built / "catalogue" / "listings.csv").read_text("utf-8").splitlines()
    shop = [int(row.split(",", 1)[0]) for row in rows[1:]]
    for stage in STAGES:
        assert np.load(built / stage.version / "ids.npy").tolist() == shop


def test_worked_examples_are_complete(built):
    cases = json.loads((built / STAGES[-1].version / "examples.json").read_text("utf-8"))["cases"]
    lengths = [len(case["history"]) for case in cases]
    assert min(lengths) == 1
    assert max(lengths) > HISTORY_LENGTH, "older listings are not read, but still left out"
    for case in cases:
        seen = {entry["itemId"] for entry in case["history"]}
        assert set(case["lists"]) == {"RELATED", "MATCHED", "RANKED"}
        assert not seen & set(case["lists"]["RANKED"])


def test_the_dot_pattern_keeps_related_numbers_together():
    rng = np.random.default_rng(1)
    # Sixteen numbers in four families that rise and fall together, dealt out in turn.
    vectors = np.repeat(rng.normal(size=(500, 4)), 4, axis=1)[
        :, np.arange(16).reshape(4, 4).T.ravel()
    ]
    vectors += rng.normal(scale=0.1, size=vectors.shape)
    pattern = draw_pattern(vectors, tries=5_000)
    assert sorted(pattern["order"]) == list(range(16)), "every number is drawn exactly once"
    family = np.array(pattern["order"]).reshape(4, 4) % 4
    beside = (family[:, 1:] == family[:, :-1]).sum() + (family[1:] == family[:-1]).sum()
    assert beside >= 12, "a random order has about 5 of these 24 neighbours in one family"
    assert pattern == draw_pattern(vectors, tries=5_000)
    assert 0 < pattern["fullAt"] < np.abs(vectors).max()


@pytest.mark.parametrize(
    ("department", "category", "expected"),
    [
        ("Toys & Collectibles", "Trading Cards", "toys-trading-cards"),
        ("Vintage & collectibles", "Home decor", "vintage-home-decor"),
        ("Toys & Collectibles", "Games & Puzzles", "toys-games-puzzles"),
    ],
)
def test_category_addresses(department, category, expected):
    assert slug(department, category) == expected


def test_the_results_page_shows_the_measured_numbers(trained):
    _, result = trained
    summary = summarise(result)
    page = report(summary)
    assert f"{summary['methods']['ranked']['recall@10']['value'] * 100:.2f}%" in page
    assert f"{summary['facts']['questions']:,}" in page
    json.dumps(summary)


class FakeEngine(BaseHTTPRequestHandler):
    active = "1-popular"

    def do_GET(self):
        self._reply(200, {"active": FakeEngine.active, "available": ["1-popular", "4-ranker"]})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if body["version"] == "4-ranker":
            previous, FakeEngine.active = FakeEngine.active, "4-ranker"
            self._reply(200, {"active": "4-ranker", "previous": previous})
        else:
            self._reply(409, {"error": "there is no release " + body["version"]})

    def _reply(self, status, body):
        self.send_response(status)
        self.end_headers()
        self.wfile.write(json.dumps(body).encode())

    def log_message(self, *_):
        pass


@pytest.fixture
def engine():
    FakeEngine.active = "1-popular"
    server = HTTPServer(("127.0.0.1", 0), FakeEngine)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{server.server_port}"
    server.shutdown()


def test_the_record_follows_what_the_engine_really_did(trained, built, engine, tmp_path):
    _, result = trained
    tracking = tmp_path / "mlflow.db"
    run_id = record_run(tracking, summarise(result))
    for stage in STAGES:
        register(tracking, run_id, built / stage.version)
    assert live_release(tracking) is None

    state, noted = activate(tracking, engine, "4-ranker")
    assert (state["active"], noted) == ("4-ranker", True)
    assert live_release(tracking) == "4-ranker"

    with pytest.raises(EngineRefused, match="no release 9-nope"):
        activate(tracking, engine, "9-nope")
    assert live_release(tracking) == "4-ranker"


def test_an_engine_that_is_not_running_is_explained():
    with pytest.raises(EngineRefused, match="can't reach the engine"):
        ask_engine("http://127.0.0.1:9")


def test_the_command_line_lists_releases(engine, capsys):
    main(["releases", "--engine", engine])
    assert capsys.readouterr().out == "* 1-popular\n  4-ranker\n"
