# Analysing and exporting results

## Prepare and score

ICHNOS tracks one selected image per sample. It uses the project entry's AnimalID or SubjectID metadata if supplied, a leading animal number such as #1- if present, or the image name otherwise.

Nucleus detection supplies the cell objects for all channels. The four geometry cutoffs (minimum and maximum area, minimum circularity, minimum solidity) are shared across channels. Edit them in the nuclear counterstain tab. Other cutoffs are specific to their channel and region.

An individual parameter preview shows whether cells meet that parameter. **Combined result** shows the result of all included cutoffs for the selected channel. A marker can use intensity and signal-based cutoffs, a trained classifier, or both. To score without a marker classifier, include at least one signal cutoff such as median intensity, contrast, or median minus local background.

**Update measurements** adds missing measurements to existing detections on the current image. Use **Combined result** to review the resulting calls before you apply. You can make individual positive or negative corrections from the relevant channel tab.

## Save, apply and export

**Save settings** stores the selected cutoffs. **Apply** saves scoring results for the current image. Applying nuclear QC can require markers to be applied again for the affected regions. If you want to change other images, use **Apply to other images** or **Apply all settings to dataset** and review the destination list.

The compact CSV has one row per configured region and side, with counts and densities. Results are grouped by region. The detailed CSV under `export_details/` includes readiness and scoring status. A blank can indicate that scoring has not been applied or that reapplication is required. A zero is a saved count of zero.

- Density is the positive count divided by analysed tissue area in mm².
- Each marker's positive total includes cells also positive for another marker.
- For two markers, the double-positive total counts cells that pass both markers once.
- To calculate the percentage of mCherry-positive cells that are also c-Fos-positive, divide double-positive cells by mCherry-positive cells and multiply by 100. Use the corresponding reference marker for your own experiment. If its count is zero or missing, the percentage is undefined.
