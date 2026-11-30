"""Generated Clock resources must not keep stale density buckets that shadow the S Duos hdpi originals."""
import importlib.util
import tempfile
from pathlib import Path

TOOL = Path(__file__).parents[2] / "tools/clock_assets.py"
spec = importlib.util.spec_from_file_location("clock_assets", TOOL)
clock_assets = importlib.util.module_from_spec(spec)
spec.loader.exec_module(clock_assets)


def test_reset_removes_stale_density_buckets():
    with tempfile.TemporaryDirectory() as tmp:
        res = Path(tmp) / "res"
        for name in ("drawable-hdpi", "drawable-xhdpi", "drawable-xxhdpi", "drawable-nodpi", "raw"):
            (res / name).mkdir(parents=True)
            (res / name / "cp_number_00.png").write_bytes(b"old")
        active = clock_assets.reset_generated_res(res, "drawable-hdpi")
        assert active == res / "drawable-hdpi"
        assert active.is_dir() and not any(active.iterdir())
        assert not (res / "drawable-xhdpi").exists(), "stale S3 xhdpi assets would win on xxxhdpi phones"
        assert not (res / "drawable-xxhdpi").exists()
        assert (res / "drawable-nodpi").is_dir() and not any((res / "drawable-nodpi").iterdir())
        assert (res / "raw").is_dir() and not any((res / "raw").iterdir())


if __name__ == "__main__":
    test_reset_removes_stale_density_buckets()
    print("clock assets density reset: 1 passed")
