import os
import sys
from pathlib import Path

# Tests run against an empty models dir + fixed token; no weights are present, so the
# API must honestly report unavailability (that behaviour is what these tests pin down).
os.environ["KAYA_API_TOKEN"] = "test-token"
os.environ["KAYA_MODELS_DIR"] = str(Path(__file__).parent / "empty_models")
sys.path.insert(0, str(Path(__file__).resolve().parent.parent.parent))
