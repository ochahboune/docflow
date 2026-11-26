import pytest
import sys, time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))


@pytest.fixture(scope="session", autouse=True)
def mock_ollama_server():
    """Start the mock Ollama server for the entire test session."""
    from test_docextract import _start_mock
    srv = _start_mock()
    time.sleep(0.1)
    yield srv
    srv.shutdown()
