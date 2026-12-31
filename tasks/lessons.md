# Lessons

- Any GitHub Actions workflow that invokes `npm run verify` must first install `scripts/verification-requirements.txt`. The repository verifier runs Python unit tests that import Pillow, NumPy, OpenCV, and jsonschema. Keep dependency installation consistent across verification and deployment workflows, and verify this path in CI rather than assuming runner-global Python packages exist.
