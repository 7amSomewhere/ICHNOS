# ICHNOS

**Interactive fluorescence analysis for QuPath**

[Try the example](examples/README.md) · [Install in QuPath](#install-in-qupath) · [Workflow guide](docs/workflow.md) · [Cite ICHNOS](#cite-ichnos)

ICHNOS lets you see which cells pass your cutoffs as you work. Start with one set of nuclei, choose the fluorescence channels and regions you want to analyse, and review marker calls before saving and exporting your counts.

![The ICHNOS preview showing a shared Green-channel cutoff and separate pass and fail counts for two synthetic regions.](docs/images/ichnos-preview.png)

*The included synthetic example, shown with one intensity cutoff across two annotations.*

## Try the example

The example has **16 synthetic cells, two regions, and two marker channels**. It comes with known counts so you can adjust a cutoff, apply the analysis, and check the exported result. QuPath can run the example using its existing nuclei. [Open the example walkthrough](examples/README.md)

## Install in QuPath

1. Open a fluorescence image in a QuPath project. Give each analysis annotation a unique name or class.
2. Copy the complete `scripts` folder into the folder that contains your `.qpproj` file.
3. In QuPath's script editor, open and run [ICHNOS.groovy](scripts/ICHNOS.groovy). In project setup, choose your nuclear counterstain, add marker channels, and map each region to its annotation name or class.
4. Choose **Existing** to reuse cell objects with nucleus outlines. For new detections, choose **StarDist** and select a compatible `.pb` model. A nucleus quality classifier is optional. [StarDist installation and model downloads](https://qupath.readthedocs.io/en/stable/docs/deep/stardist.html)

Compatibility checks covered **QuPath 0.7.0 and 0.7.1**. The StarDist checks used extension **0.6.0**.

## Review and export

Select the image for analysis with **Use this image for this animal**. ICHNOS tracks one selected image per sample ID. Tune a cutoff for one annotation or choose **All annotations on this image** to adjust it across regions and see the results side by side.

Enable filters with **Include in scoring** and check **Combined result**. You can also mark individual cells positive or negative. Each marker total includes its double-positive cells. The combined result counts the shared cells once.

| In the preview | What it does |
| --- | --- |
| **Save settings** | Saves your cutoff choices for later. |
| **Apply** | Saves the scoring results for the current image. |
| **Export all saved results** | Collects applied counts and densities into CSV files. |

New projects write a compact CSV at `ichnos/ICHNOS_counts.csv` and a detailed CSV under `export_details/`. The transfer controls let you reuse settings across images. Before using counts in a study, check representative images against manual annotations. [Workflow and export details](docs/workflow.md)

## Project scripts

| Script | Purpose |
| --- | --- |
| [ICHNOS.groovy](scripts/ICHNOS.groovy) | Open the analysis preview. |
| [ICHNOS - Project Setup.groovy](scripts/ICHNOS%20-%20Project%20Setup.groovy) | Edit channels, regions and detector settings. |
| [ICHNOS - Export Saved Results.groovy](scripts/ICHNOS%20-%20Export%20Saved%20Results.groovy) | Export applied counts and densities across the project. |

You can edit the Groovy files in VS Code and run the installed scripts in QuPath. [Source guide](docs/source-guide.md) · [QuPath's guide to external editors](https://qupath.readthedocs.io/en/stable/docs/scripting/scripting_setups.html)

## Cite ICHNOS

Use [CITATION.cff](CITATION.cff) for the software citation and record the version or commit you used. The [credits and citations](docs/credits.md) page lists the relevant methods, dependencies and bundled assets.

## License

The ICHNOS source code is licensed under the [GNU General Public License, version 3](LICENSE). The bundled Chakra Petch fonts are licensed separately under the [SIL Open Font License 1.1](scripts/ichnos/assets/fonts/OFL.txt).
