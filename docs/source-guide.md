# Source guide

The three scripts directly under `scripts/` are the QuPath entry points. The `scripts/ichnos/` files are loaded relative to the open project's folder.

| Area | Files |
| --- | --- |
| Setup and configuration | `ProjectSetup.groovy`, `ProjectConfig.groovy`, `SetupRevision.groovy`, `ClassifierOptions.groovy` |
| Preview and region controls | `AnalysisPreview.groovy`, `ChannelPreview.groovy`, `AllRegions.groovy`, `OperationProgress.groovy`, `Preview.css` |
| Nuclei and measurements | `NucleusDetection.groovy`, `DapiPreparation.groovy`, `GenericPreparation.groovy`, `SignalMeasurements.groovy`, `FlexibleSignals.groovy`, `PixelOps.groovy` |
| Scoring, image actions and transfer | `AnalysisCore.groovy`, `MarkerApplication.groovy`, `CurrentImageActions.groovy`, `ImageTransfer.groovy` |
| Visibility | `MarkerVisibility.groovy`, `FlexibleVisibility.groovy`, `StartupVisibility.groovy` |
| Export | `ResultsCsv.groovy`, `ResultsWorkbook.groovy` |

ICHNOS detects earlier settings formats and preserves the object metadata used to reopen saved analyses. The optional workbook writer uses a compatible template supplied by the QuPath project.

Opening ICHNOS enables marker visibility for that QuPath session. To enable it when a saved project opens, install a copy of `scripts/ichnos/StartupVisibility.groovy` as a QuPath startup script. Update that copy when upgrading ICHNOS. The startup script looks up the current project's ICHNOS files.

The optional intro and header watermark use a project-local `scripts/ichnos/assets/ichnos-logo.png` when present. The interface opens directly on installations without that asset.
