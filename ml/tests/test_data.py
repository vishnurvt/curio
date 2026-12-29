import json

import pytest

from curio.fetch import BudgetExceeded, SourceFile, choose_files, expected_transfer
from curio.prepare import CHECKS, DataCheckFailed, build_snapshot, check, open_warehouse, prepare
from curio.report import data_report


def _file(i: int, size: int = 100) -> SourceFile:
    return SourceFile(f"{i}.parquet", f"https://example.test/{i}", size, i * 10, i * 10 + 9)


def test_chosen_files_are_spread_over_all_shoppers():
    files = [_file(i) for i in reversed(range(100))]
    chosen = choose_files(files, 10, budget_bytes=10_000)
    firsts = [f.first_user for f in chosen]
    assert firsts == sorted(firsts)
    assert len(set(firsts)) == 10
    assert firsts[0] < 100
    assert firsts[-1] > 890


def test_refuses_a_plan_over_budget():
    files = [_file(i) for i in range(10)]
    exact = expected_transfer(files)
    assert len(choose_files(files, 10, exact)) == 10
    with pytest.raises(BudgetExceeded):
        choose_files(files, 10, exact - 1)


def test_running_twice_gives_the_same_tables(raw_dir, tmp_path):
    prints = []
    for run in ("a", "b"):
        path = tmp_path / f"{run}.duckdb"
        prepare(raw_dir, path)
        prepare(raw_dir, path)  # on top of itself, too
        con = open_warehouse(path)
        prints.append(
            [
                con.execute(f"SELECT bit_xor(hash(t)), count(*) FROM {t} t").fetchone()
                for t in ("events", "listings", "events_keyed", "touches")
            ]
        )
        con.close()
    assert prints[0] == prints[1]


@pytest.mark.parametrize(
    "damage",
    [
        "INSERT INTO events SELECT * FROM events LIMIT 1",
        "UPDATE listings SET name = '' WHERE item_row = 0",
        "UPDATE listings SET price = -5 WHERE item_row = 0",
        "DELETE FROM listings WHERE item_row = 3",
        "INSERT INTO listings SELECT * FROM listings LIMIT 1",
    ],
)
def test_checks_catch_broken_data(raw_dir, tmp_path, damage):
    path = tmp_path / "broken.duckdb"
    prepare(raw_dir, path)
    con = open_warehouse(path)
    con.execute(damage)
    with pytest.raises(DataCheckFailed):
        check(con)
    con.close()


def test_clean_data_passes_every_check(con):
    assert len(CHECKS) >= 9
    check(con)


def test_snapshot_ignores_everything_after_the_cutoff(con):
    settings = {"active_days": 7, "min_shoppers": 2, "popularity_days": 7}
    query = "SELECT * FROM snapshot_items ORDER BY item_row"
    build_snapshot(con, "2023-05-20", **settings)
    before = con.execute(query).fetchall()
    con.execute("BEGIN")
    con.execute("DELETE FROM events_keyed WHERE happened_at >= '2023-05-20'")
    build_snapshot(con, "2023-05-20", **settings)
    after = con.execute(query).fetchall()
    con.execute("ROLLBACK")
    assert before
    assert before == after


def test_snapshot_drops_sold_and_reserved_listings(con):
    con.execute("BEGIN")
    build_snapshot(con, "2023-05-27", 7, 2, 7)
    rows = [r[0] for r in con.execute("SELECT item_row FROM snapshot_items LIMIT 7").fetchall()]
    con.execute("UPDATE listings SET sold_at = '2023-05-26' WHERE item_row = ?", [rows[0]])
    dropped = ["Teapot, reserved for Sam", "Beach swimsuit figure", "Statue (Cast-Off)"]
    kept = ["Card holder, custom paint", "SpongeBob Bikini Bottom playset", "Bunny plush"]
    for row, name in zip(rows[1:], dropped + kept, strict=True):
        con.execute("UPDATE listings SET name = ? WHERE item_row = ?", [name, row])
    build_snapshot(con, "2023-05-27", 7, 2, 7)
    left = {r[0] for r in con.execute("SELECT item_row FROM snapshot_items").fetchall()}
    con.execute("ROLLBACK")
    assert left.isdisjoint(rows[:4])
    assert left.issuperset(rows[4:])


def test_report_covers_the_slice(con, tmp_path):
    (tmp_path / "x.json").write_text(
        json.dumps({"rows": 10, "shoppers": 2, "events_by_category": [["Books", "item_view", 10]]})
    )
    text = data_report(con, tmp_path)
    assert "0.0% of those actions are in our two categories" in text
    assert "## Missing values" in text
