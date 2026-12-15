# ICHNOS

ICHNOS is an interactive QuPath workflow for fluorescence image analysis. It detects or reuses nuclei, measures signals in configurable channels, and lets you tune region-specific cutoffs before saving counts. Each accepted nucleus can contribute to multiple marker totals and is counted once in a combined-marker result.

## Try the example

[Create a small synthetic QuPath project](examples/README.md) to practise adjusting cutoffs, applying marker calls and exporting counts.

## Install in QuPath

1. Create or open a QuPath project, then open a fluorescence image. Give your analysis annotations unique names or classes.
2. Copy the complete `scripts` folder into the folder that contains your `.qpproj` file. Keep `scripts/ichnos` and its assets together.
3. In QuPath's script editor, open and run [ICHNOS.groovy](scripts/ICHNOS.groovy). In project setup, choose a nuclear counterstain, add the markers you want to quantify, and map each analysis region to an annotation name or class.
4. Choose **Existing** to reuse QuPath cell objects that have nucleus outlines. To detect new nuclei, install the StarDist extension and select a compatible `.pb` model in project setup. The original workflow used StarDist extension 0.6.0 with QuPath 0.7.x. [StarDist setup and model downloads](https://qupath.readthedocs.io/en/stable/docs/deep/stardist.html)
5. Choose whether to use a nucleus quality classifier. You can use cutoffs alone, train your own classifier, or import a compatible QuPath Random Trees object classifier.

| Script | Purpose |
| --- | --- |
| [ICHNOS.groovy](scripts/ICHNOS.groovy) | Open the analysis preview. |
| [ICHNOS - Project Setup.groovy](scripts/ICHNOS%20-%20Project%20Setup.groovy) | Review or revise channels, regions and detector settings. |
| [ICHNOS - Export Saved Results.groovy](scripts/ICHNOS%20-%20Export%20Saved%20Results.groovy) | Export applied counts and densities across the project. |

## Analyse an image

1. In the preview, click **Use this image for this animal** to select the image for analysis. ICHNOS uses one image per sample ID. Prepare nuclei or update measurements as needed, then review the nuclear counterstain and each marker.
2. Use **Include in scoring** to enable cutoffs and **Combined result** to review them together. **All annotations on this image** lets you tune a cutoff across the configured regions in the current image.
3. Use **Apply** to commit the reviewed results for the current image. **Save settings** stores slider choices. Use the separate transfer controls when you intend to apply settings to other images.
4. Use **Export counts** to collect applied results for the project. New projects write `ichnos/ICHNOS_counts.csv` and a detailed CSV. See [Analyzing and exporting results](docs/workflow.md).

## Edit in Visual Studio Code

Open this folder with **File → Open Folder** in VS Code. Edit the Groovy files here and run the installed scripts inside QuPath. When developing against a test project, copy the updated `scripts` folder into that project and run its launcher. You can also open the installed script directly in VS Code for local testing. [QuPath's guide to external editors](https://qupath.readthedocs.io/en/stable/docs/scripting/scripting_setups.html)

See [Source guide](docs/source-guide.md) for the code layout and [Credits](docs/credits.md) for dependencies and publications.

Review detections and cutoffs against representative images and manual annotations before relying on counts in a study.
