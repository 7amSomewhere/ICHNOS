# Try ICHNOS with a synthetic image

The example creates a small three-channel image with two regions and sixteen predefined nuclei. You can try sliders, marker scoring and export without installing a classifier or StarDist.

1. In QuPath, create a new project in an empty folder outside the ICHNOS download. Copy the download's `scripts` folder into your new QuPath project folder.
2. Open **Automate → Show script editor**. In the editor, open [Create ICHNOS Example.groovy](Create%20ICHNOS%20Example.groovy) and click **Run**. Open **ICHNOS synthetic example** from the project image list.
3. In the script editor, run `scripts/ICHNOS.groovy` from your QuPath project. Review the preset channels and regions, then click **Continue to preview**.
4. In **Green**, try the **Nucleus mean intensity** slider. In **Red**, try **Whole-cell mean intensity**. Set each cutoff back to **100**, then choose **Combined result** to review the calls.
5. Apply the full analysis from the combined-marker tab, then click **Export counts** to write `ichnos/ICHNOS_counts.csv`.

With the supplied cutoffs and no manual corrections, the export should contain these counts.

| Region | Blue nuclei | Green positive | Red positive | Positive for both |
| --- | ---: | ---: | ---: | ---: |
| Region A | 8 | 4 | 4 | 2 |
| Region B | 8 | 2 | 5 | 1 |

Every pixel, cell outline and intensity in this example is synthetic. The expected counts serve as a workflow check.
