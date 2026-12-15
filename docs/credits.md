# Credits and citations

## ICHNOS

Panagiotis Papadimitropoulos developed ICHNOS during research in the Barbier Lab at Linköping University. [The Barbier Lab](https://liu.se/en/research/csan/labs/the-barbier-lab)

If you use ICHNOS in a publication, cite the software and report the version or commit you used. Use [CITATION.cff](../CITATION.cff) for the software citation. Cite the applicable methods and dependencies below as well.

## Software and methods

- **QuPath** provides the image viewer, object hierarchy, scripting API, and access to OpenCV. Cite Bankhead et al. (2017), *QuPath: Open source software for digital pathology image analysis*. [QuPath citation guidance](https://qupath.readthedocs.io/en/stable/docs/intro/citing.html)
- **StarDist** provides optional nucleus detection through the QuPath StarDist extension. Cite Schmidt, Weigert, Broaddus and Myers (2018), *Cell Detection with Star-convex Polygons*. [StarDist paper](https://arxiv.org/abs/1806.03535), [QuPath StarDist extension](https://github.com/qupath/qupath-extension-stardist)
- **Pretrained StarDist weights** are obtained separately. If you use `dsb2018_heavy_augment.pb`, record the model filename and its source. Uwe Schmidt and Martin Weigert trained the original model and the QuPath model repository provides the converted version. [StarDist model credits and terms](https://github.com/qupath/models/tree/main/stardist#credit--reuse)
- **OpenCV** provides Random Trees classification via QuPath. The optional classifier can be used to score nucleus quality and marker positivity. [OpenCV](https://opencv.org/), [Breiman, 2001](https://doi.org/10.1023/A:1010933404324)
- **Bio-Formats**, developed by the Open Microscopy Environment consortium, supplies the OME-TIFF writer used in the synthetic example. [Bio-Formats citation guidance](https://bio-formats.readthedocs.io/en/v8.3.0-1/about/index.html#license-copyright-and-citation), [Linkert et al., 2010](https://doi.org/10.1083/jcb.201004104)

## Bundled assets

The Chakra Petch typeface is copyright the Chakra Petch Project Authors. The bundled font files are covered by the [SIL Open Font License 1.1](../scripts/ichnos/assets/fonts/OFL.txt).
