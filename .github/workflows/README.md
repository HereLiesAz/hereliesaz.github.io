# Repository automation

<!-- central-workflow-outcomes:begin -->
## Workflow outcomes

Latest completed execution across refs. Append `&view=json` to a badge URL for the exact executor, run/attempt and links; `&view=run` opens the archive when available, otherwise native Actions.
Central outcomes and logs live on this repository's `workflow-outcomes` branch: `runs/<run-id>/<attempt>/` (primary) or `runs/1504479950/<run-id>/<attempt>/` (secondary). Local CI logs stay in native Actions.
After cloning a starter, verify the badge URL uses the new repository ID and confirm it in JSON when an outcome exists; sync refreshes inherited badge IDs. [Live progress and log delivery](https://github.com/HereLiesAz/workflows/blob/main/docs/WORKFLOW_OUTCOMES.md#live-progress-subscriptions) are relayed by the Worker without a reporting Actions run.
Central hand-off tracker runs do not count as execution. Reusable workflows are reported by their callers.
A grey unknown badge means no recorded outcome. No logs are stored in this README.

| Workflow | Execution | Outcome |
| --- | --- | --- |
| Android admin verification | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fandroid-verify.yml)](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fandroid-verify.yml&view=run) |
| Dedup Scan | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fdedup_scan.yml)](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fdedup_scan.yml&view=run) |
| Deploy Site (The Gallery) | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fdeploy.yml)](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fdeploy.yml&view=run) |
| Labeler | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Flabel.yml)](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Flabel.yml&view=run) |
| Publish Admin Staging | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fpublish_admin_staging.yml)](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fpublish_admin_staging.yml&view=run) |
| Remove Painting | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fremove_painting.yml)](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Fremove_painting.yml&view=run) |
| Theater Bake | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Ftheater_bake.yml)](https://workflows.hereliesaz.workers.dev/outcome/1148736516?workflow=.github%2Fworkflows%2Ftheater_bake.yml&view=run) |

<!-- central-workflow-outcomes:end -->
