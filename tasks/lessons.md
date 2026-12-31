# Lessons

- Any GitHub Actions workflow that invokes `npm run verify` must first install `scripts/verification-requirements.txt`. The repository verifier runs Python unit tests that import Pillow, NumPy, OpenCV, and jsonschema. Keep dependency installation consistent across verification and deployment workflows, and verify this path in CI rather than assuming runner-global Python packages exist.


## Empty incremental work queues

A pending/incremental job with zero eligible inputs is a successful no-op, not a failure. Preserve the existing output/cache and let downstream validation decide whether the full artifact set is still valid. Keep explicit-ID and full-bake requests strict so missing requested inputs still fail.
