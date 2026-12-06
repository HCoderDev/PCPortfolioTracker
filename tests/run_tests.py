import os
import sys

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), '..')))

import pytest


if __name__ == '__main__':
    tests_dir = os.path.dirname(os.path.abspath(__file__))
    sys.exit(pytest.main(['-v', tests_dir]))
