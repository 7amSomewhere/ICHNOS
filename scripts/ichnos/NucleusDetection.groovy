/** Detect and measure nuclei in one isolated analysis region. Run through ICHNOS. */

import java.util.Locale
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import qupath.lib.common.ColorTools
import qupath.lib.objects.PathCellObject
import qupath.lib.classifiers.object.ObjectClassifiers
import qupath.lib.objects.PathObjects
import qupath.lib.regions.RegionRequest
import qupath.lib.images.servers.ColorTransforms
import qupath.opencv.ops.ImageOp
import qupath.opencv.ops.ImageOps

if (!binding.hasVariable('preparation'))
    throw new IllegalStateException('Run nucleus preparation from the ICHNOS preview.')

def MODE = preparation.mode
def DAPI_QC_MODEL_FILE = 'DAPI_quality_corrected_reference_v4.json'
// Keep the recorded measurement version stable for comparisons with saved runs.
def ANALYSIS_VERSION = 'v5.1-dapi-qc-qc-metrics-2026-11-04'

def GLOBAL_SETTINGS = [
    // ---- 1. DAPI cell detection: the ONLY detection ---------------------------------
    // 'stardist' = StarDist deep-learning nucleus detection (needs the StarDist extension and
    //              a compatible model such as dsb2018_heavy_augment.pb).
    // 'existing' = do not detect; use the nuclei already in the analysis region
    //              (e.g. after running InstanSeg / Cellpose / StarDist yourself, or after manual fixes)
    dapiDetector: 'stardist',
    stardistModel: buildFilePath(PROJECT_BASE_DIR, 'models', 'dsb2018_heavy_augment.pb'),
    stardistThreshold: 0.35d,         // detection confidence 0-1; lower = also dimmer / less sharp nuclei
    stardistPixelSizeUm: 0.5d,        // resolution StarDist works at
    stardistCellExpansionUm: 1.0d,    // outline QuPath draws around each nucleus (display, artifact overlap);
                                      //   mCherry is measured in the separate soma region (mcherrySomaUm)
    // How DAPI is scaled to 0-1 before StarDist sees it:
    //   'annotation' = from the DAPI pixels INSIDE the analysis region of this image (new default).
    //                  The old whole-image scaling is set by the brightest structures of the whole section
    //                  (dense cell layers, edges, debris), which pushes the pale, textured (neuronal) nuclei
    //                  in the analysis region so low that StarDist skips them.
    //   'image'      = the old behaviour (whole image, 0.2-99.8 percentiles).
    stardistNormalization: 'annotation',
    stardistNormLow: 1.0d,            // percentile of the counterstain signal that becomes 0
    stardistNormHigh: 99.5d,          // percentile that becomes 1. LOWER (e.g. 98-99) = pale nuclei look brighter
    stardistGamma: 1.0d,              // 1 = off. Try 0.6-0.8 if pale nuclei are still missed: brightens dim
                                      //   nuclei relative to bright ones (also brightens background a little)

    // ---- 1b. Reject false DAPI detections, e.g. the out-of-focus glow beside a bright nucleus.
    // A detection is rejected (not counted as a cell at all) if ANY of these fail. 0 = test off.
    dapiMinContrast: 2.0d,            // Legacy rule diagnostic; dapi_qc does not use this as a hard rejection.
                                      //   The offset is now subtracted first: with an offset of ~900 the old ratio
                                      //   squeezed every cell towards 1 and rejected pale real nuclei.
                                      //   SET FROM THE HISTOGRAM of 'Custom: DAPI contrast'
    dapiCameraOffset: -1.0d,          // grey level of a pixel that received no light. -1 = estimate it per
                                      //   hemisphere (0.1st percentile of the pixels read); or type your value
    dapiMinEdgeDrop: 0.25d,           // Legacy rule diagnostic; dapi_qc does not use this as a hard rejection.
                                      //   outside it) / (nucleus - background). Out-of-focus nuclei (other focal
                                      //   planes) have soft edges and low values. 0 = off (all nuclei are counted).
                                      //   0.25 = mild; raise towards 0.4 to be stricter.
                                      //   SET FROM THE HISTOGRAM of 'Custom: DAPI edge drop' if you only want
                                      //   in-focus nuclei (their cFos / mCherry can be judged reliably)
    dapiShellGapUm: 1.0d,
    dapiMinRelBrightness: 0.20d,      // DAPI above local background, as a fraction of the hemisphere's median
                                      //   nucleus. Rejects 'nuclei' that StarDist draws in the dark gaps
                                      //   between real nuclei (they are ~0 or negative). Pale real nuclei are
                                      //   typically 0.3+. SET FROM 'Custom: DAPI brightness vs median nucleus'
    dapiMinAreaUm2: 15.0d,            // nucleus area limits (um^2). Real nuclei here are ~ 6-15 um across
    dapiMaxAreaUm2: 250.0d,           //   (~30-180 um^2). Very large objects are blurred, merged blobs. 0 = off
    dapiShellWidthUm: 1.5d,
    dapiMinSolidity: 0.80d,           // area / convex-hull area; crescents and fragments are low (~0.6)
    dapiShapeOnlyIfDimmerThan: 0.60d, // ...but only for objects dimmer than this fraction of the hemisphere's
                                      //   median nucleus (above background). A bright nucleus with a ragged
                                      //   outline is a real cell and is kept. 0 = shape test applies to all
    dapiHaloMaxRatio: 0.50d,          // halo = less than this fraction as bright (above background) as a
    dapiHaloMaxFarRetention: 0.70d,   //   touching nucleus AND its far side (away from that nucleus) keeps
    dapiHaloGapUm: 2.0d,              //   less than this fraction of its brightness. Touching = edges within this distance
    dapiQcReviewAgreement: 0.80d,     // provisional native classifier agreement; below this, send to human review

    // ---- Pixel measurements ----------------------------------------------------------
    analysisPixelSizeUm: 0.5d,        // pixels are read at this resolution (smaller = slower, more memory)
    smoothingRadiusPx: 1,             // light smoothing before per-pixel coverage and shape (0 = off)

    // ---- Local background: a ring around each cell ----------------------------------
    backgroundRingUm: 10.0d,          // surrounding area sampled around each cell's soma region; the cell's
                                      //   own soma and ALL nuclei are left out
    backgroundPercentile: 0.25d,      // background percentile for DAPI and other channels (cFos/mCherry: below)
    minRingPixels: 50,

    // ---- 2-4. cFos and mCherry: the SAME four tests, each in its own region ------------
    // cFos is nuclear, so it is measured in the DAPI NUCLEUS. mCherry (hM3Dq-mCherry, membrane /
    // soma) is measured in the SOMA = the nucleus grown by mcherrySomaUm, stopping where it meets
    // a neighbour's soma. (This is independent of the 1 um outline QuPath draws.)
    // A cell is positive for a marker only if ALL four tests pass:
    //   1. Brightness: median of the region >= local background + MinAboveBackground (grey levels).
    //      Local background = the BackgroundPercentile of the surroundings (cFos 25th, mCherry 50th).
    //      Median >= cutoff means at least HALF the region is above the cutoff, so a few bright dots
    //      (speckles, a thin fibre) cannot make it positive. Margins are in raw grey levels, so they
    //      are only comparable between images taken with the same exposure / gain.
    //   2. Sharp edge: EdgeDrop = (region - thin shell just outside it) / (region - background)
    //      >= MinEdgeDrop. Real signal stops at the edge of its region; out-of-focus glow and haze
    //      continue past it. (The shell leaves out other nuclei for cFos, other cells for mCherry.)
    //   3. Round shape: the above-cutoff signal within ShapeRadiusUm of the nucleus has
    //      elongation <= MaxElongation (1 = round; fibres ~4 or more).
    //   4. Centroid: the centre of that signal lies INSIDE the nucleus/soma (centroid colocalisation,
    //      Lachmanovich et al. 2003), so signal from a neighbour or a passing fibre is not counted.
    // Double-positive = positive for both markers in the same DAPI cell.
    // No intensity ratios are used: raw images carry a camera offset (~900 grey levels), which makes
    // a ratio such as "1.2 x background" depend on the camera rather than on the signal.
    cfosBackgroundPercentile: 0.25d,  // cFos background has no haze: the lower quarter of the surroundings
    cfosMinAboveBackground: 200.0d,
    cfosMinEdgeDrop: 0.40d,           // 0 = off. SET FROM THE HISTOGRAM of 'Custom: cFos edge drop'
    cfosShellGapUm: 1.0d,             // shell starts this far outside the region (beyond the optical blur) ...
    cfosShellWidthUm: 1.5d,           // ... and is this wide
    cfosShapeRadiusUm: 6.0d,          // disk for shape and centroid (nucleus radius ~4-5 um)
    cfosMaxElongation: 3.0d,

    mcherrySomaUm: 3.0d,              // how far the soma region extends beyond the nucleus (Voronoi-limited)
    mcherryBackgroundPercentile: 0.50d, // median of the surroundings: diffuse mCherry haze / neuropil raises
                                        //   the background, so a cell must be brighter than the haze around it
    mcherryMinAboveBackground: 150.0d,
    mcherryMinEdgeDrop: 0.40d,        // SET FROM THE HISTOGRAM of 'Custom: mCherry edge drop'
    mcherryShellGapUm: 1.0d,
    mcherryShellWidthUm: 1.5d,
    mcherryShapeRadiusUm: 10.0d,      // larger: the soma extends beyond the nucleus
    mcherryMaxElongation: 3.0d,

    // ---- 5. Artifacts ---------------------------------------------------------------
    artifactOverlapFraction: 0.10d,   // manual: excluded if the centroid is inside or >= this part overlaps
    artifactAutoMode: 'exclude',      // Legacy modes: 'exclude', 'flag' or 'off'; dapi_qc sends auto flags to review.
    artifactMadK: 6.0d,               // local background > hemisphere median + K robust SDs ...
    artifactMinChannels: 2,           // ... in at least this many channels at the same time ...
    artifactClusterRadiusUm: 30.0d,   // ... and at least artifactMinClusterCells such cells
    artifactMinClusterCells: 3        //     within this radius (an artifact is an area, not one cell)
]

def name = preparation.entry.getImageName()
def server = getCurrentServer()
if (server.getMetadata().isRGB()) {
    println name + ': RGB image (label/overview) - skipped'
    return
}

def calibration = server.getPixelCalibration()
double pw = calibration.getPixelWidthMicrons()
double ph = calibration.getPixelHeightMicrons()
if (!(pw > 0) || !(ph > 0))
    throw new IllegalStateException(name + ': the image has no pixel size in microns')

def settings = new LinkedHashMap(GLOBAL_SETTINGS)
settings.putAll(preparation.settings)
def settingsSource = preparation.settingsSource
def autoMode = preparation.artifactMode ?: (settings.artifactAutoMode as String).toLowerCase()
if (!(autoMode in ['exclude', 'flag', 'off']))
    throw new IllegalArgumentException('Use exclude, flag or off for automatic artifact handling.')

def num = { String key -> settings[key] as double }
def ge = { double a, double b -> !Double.isNaN(a) && !Double.isNaN(b) && a >= b }
def le = { double a, double b -> !Double.isNaN(a) && !Double.isNaN(b) && a <= b }

// ---- Channels -------------------------------------------------------------------
def channelNames = server.getMetadata().getChannels().collect { it.getName() }
def chIdx = { String nm -> channelNames.findIndexOf { it.equalsIgnoreCase(nm) } }
int dapiIndex = chIdx(preparation.channels.nuclear)
int cfosIndex = chIdx(preparation.channels.marker1)
int mchIndex = chIdx(preparation.channels.marker2)
if (name.toLowerCase(Locale.ROOT).contains('overview') && (cfosIndex < 0 || mchIndex < 0)) {
    println name + ': overview without analysis channels - skipped'
    return
}
if ([dapiIndex, cfosIndex, mchIndex].any { it < 0 })
    throw new IllegalStateException(name + ': required analysis channels are missing. Found ' + channelNames)

def labelOf = { o -> ((o.getName() ?: '') + ' ' + (o.getPathClass() ?: '')).toLowerCase(Locale.ROOT) }
def isArtifact = { o ->
    def label = labelOf(o)
    label.contains('artifact') || label.contains('exclude')
}
def allAnnotations = getAnnotationObjects().toList()
def analysisAnnotation = preparation.annotation
if (!allAnnotations.contains(analysisAnnotation) || !analysisAnnotation.getROI()?.isArea() || isArtifact(analysisAnnotation))
    throw new IllegalStateException(name + ': expected one isolated analysis region with an area outline.')
def annotations = [analysisAnnotation]
def artifactAnnotations = allAnnotations.findAll { isArtifact(it) }.toList()

// Avoid replacing a labeled training hierarchy during a new detection run.
def nestedProtected = allAnnotations.findAll { other ->
    if (annotations.contains(other) || isArtifact(other)) return false
    def parent = other.getParent()
    while (parent != null) {
        if (annotations.contains(parent)) return true
        parent = parent.getParent()
    }
    false
}
if (nestedProtected && (settings.dapiDetector as String).toLowerCase(Locale.ROOT) != 'existing')
    throw new IllegalStateException(name + ': nested training/other annotations are present within the analysis region. ' +
        "Use dapiDetector: 'existing' to preserve the current detections, or prepare a separate training copy before redetection.")
if (nestedProtected.any { a -> !a.getChildObjects().isEmpty() })
    throw new IllegalStateException(name + ': nested annotations contain objects. The measurement workflow ' +
        'does not yet support that training hierarchy; export diagnostics and use a separate training copy.')

println name + ': preparing ' + (analysisAnnotation.getName() ?: analysisAnnotation.getPathClass()) +
    ', area ' + Math.round(analysisAnnotation.getROI().getScaledArea(pw, ph)) + ' um2'

if (MODE == 'dapi_qc') {
    def qcModelFile = new File(buildFilePath(PROJECT_BASE_DIR, 'models', DAPI_QC_MODEL_FILE))
    if (!qcModelFile.isFile())
        throw new IllegalStateException('DAPI quality model not found: ' + qcModelFile.getAbsolutePath() +
            '. Install ' + DAPI_QC_MODEL_FILE + ' under the project models folder.')
}
setImageType('FLUORESCENCE')

// ---- Display classes --------------------------------------------------------------
def makeClass = { String n, int r, int g, int b ->
    def pc = getPathClass(n)
    try { pc.setColor(ColorTools.packRGB(r, g, b)) } catch (e) { }
    pc
}
def NEG_CELL    = makeClass('DAPI_cell',                  0, 120, 255)  // blue:    negative for both
def CFOS_CELL   = makeClass('cFos_cell',                255, 140,   0)  // orange:  cFos only
def MCH_CELL    = makeClass('mCherry_cell',             255,   0, 255)  // magenta: mCherry only
def DBL_CELL    = makeClass('cFos_mCherry_double',      255, 255, 255)  // white:   double-positive
def EXCL_CELL   = makeClass('artifact_excluded',        128, 128, 128)  // grey:    excluded
def REJ_CELL    = makeClass('DAPI_rejected',            160,   0,   0)  // dark red: not a real nucleus
def DAPI_QC_COUNT  = makeClass('DAPI_QC_count',          51, 170, 255)  // blue: high-agreement model count
def DAPI_QC_IGNORE = makeClass('DAPI_QC_ignore',        156,  38,  38)  // dark red: high-agreement model ignore
def DAPI_QC_REVIEW = makeClass('DAPI_QC_review',        255, 212,   0)  // yellow: manual review required

// ---- 1. DAPI detection (the only detection) ---------------------------------------
// Remove leftovers from older runs that ended up under artifact annotations.
def stale = artifactAnnotations.collectMany { a -> a.getChildObjects().findAll { it.isDetection() } }
if (stale)
    removeObjects(stale, true)
def artifactBackup = artifactAnnotations.collect { [roi: it.getROI(), cls: it.getPathClass(), name: it.getName()] }

def detector = (settings.dapiDetector as String).toLowerCase()
if (detector == 'stardist') {
    def modelFile = new File(settings.stardistModel as String)
    if (!modelFile.isFile())
        throw new IllegalStateException('StarDist model not found: ' + modelFile.getPath() +
            '. Check stardistModel in GLOBAL_SETTINGS (use forward slashes).')
    def sdClass
    try {
        sdClass = this.class.classLoader.loadClass('qupath.ext.stardist.StarDist2D')
    } catch (ClassNotFoundException e) {
        throw new IllegalStateException('The StarDist extension is not installed (Extensions -> Manage extensions), ' +
            "or set dapiDetector: 'watershed'")
    }
    // Clear old detections first (StarDist adds to what is there)
    def old = annotations.collectMany { a -> a.getChildObjects().findAll { it.isDetection() } }
    if (old)
        removeObjects(old, true)
    def sdBuilder = sdClass.builder(modelFile.getAbsolutePath())
        .threshold(num('stardistThreshold'))
        .channels(preparation.channels.nuclear)
    def normMode = (settings.stardistNormalization as String).toLowerCase()
    if (!(normMode in ['annotation', 'image']))
        throw new IllegalArgumentException("stardistNormalization must be 'annotation' or 'image', not '" + normMode + "'")
    if (normMode == 'annotation') {
        // Fixed scaling from the DAPI pixels inside the analysis region (read at ~1 um/pixel).
        // The same numbers are used for every tile, so tiles with only background are not stretched
        // (no 'hallucinated' nuclei), and the scaling is set by the analysis region, not by the
        // brightest structures elsewhere in the section.
        double dsNorm = Math.max(1.0d, 1.0d / pw)
        def parts = []
        annotations.each { a ->
            def roi = a.getROI()
            int x0 = Math.max(0, (int) Math.floor(roi.getBoundsX()))
            int y0 = Math.max(0, (int) Math.floor(roi.getBoundsY()))
            int x1 = Math.min(server.getWidth(),  (int) Math.ceil(roi.getBoundsX() + roi.getBoundsWidth()))
            int y1 = Math.min(server.getHeight(), (int) Math.ceil(roi.getBoundsY() + roi.getBoundsHeight()))
            def ras = server.readRegion(RegionRequest.createInstance(server.getPath(), dsNorm, x0, y0, x1 - x0, y1 - y0)).getRaster()
            int ww = ras.getWidth()
            int hh = ras.getHeight()
            float[] d = ras.getSamples(0, 0, ww, hh, dapiIndex, (float[]) null)
            def mimg = new BufferedImage(ww, hh, BufferedImage.TYPE_BYTE_GRAY)
            def g = mimg.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
            g.scale(ww / (double) (x1 - x0), hh / (double) (y1 - y0))
            g.translate(-1.0d * x0, -1.0d * y0)
            g.setColor(Color.WHITE)
            g.fill(roi.getShape())
            g.dispose()
            parts << CellSignal.selectMasked(d, ((java.awt.image.DataBufferByte) mimg.getRaster().getDataBuffer()).getData())
        }
        double[] pr = CellSignal.percentilesOf(parts as List<float[]>, [num('stardistNormLow'), num('stardistNormHigh')] as double[])
        double lo = pr[0]
        double hi = pr[1]
        if (Double.isNaN(lo) || !(hi > lo))
            throw new IllegalStateException(name + ': could not scale DAPI from the analysis region (low ' + lo + ', high ' + hi + ')')
        def ops = [ImageOps.Core.subtract(lo), ImageOps.Core.divide(hi - lo)]
        double gamma = num('stardistGamma')
        if (gamma > 0 && Math.abs(gamma - 1.0d) > 1e-6) {
            try {
                ops << ImageOps.Core.clip(0.0d, 100.0d)     // no negative values before the power
                ops << ImageOps.Core.power(gamma)
            } catch (MissingMethodException e) {
                ops = ops.take(2)
                println name + ': WARNING - this QuPath version has no clip/power image operation; stardistGamma ignored'
            }
        }
        sdBuilder = sdBuilder.preprocess(ops as ImageOp[])
        println name + ': StarDist DAPI scaling from the analysis region: ' + String.format(Locale.US, '%.0f', lo) + ' -> 0, ' +
                String.format(Locale.US, '%.0f', hi) + ' -> 1' + (gamma != 1.0d ? ', gamma ' + gamma : '')
    } else {
        // Old behaviour: normalise over the WHOLE image (StarDist extension >= 0.4)
        def globalNorm = null
        try {
            globalNorm = sdClass.imageNormalizationBuilder().maxDimension(4096).percentiles(0.2d, 99.8d).build()
        } catch (MissingMethodException e) { }
        if (globalNorm != null && sdBuilder.respondsTo('preprocessGlobal'))
            sdBuilder = sdBuilder.preprocessGlobal(globalNorm)        // current extension
        else if (globalNorm != null)
            sdBuilder = sdBuilder.preprocess(globalNorm)              // extension 0.4.x
        else {
            println name + ': WARNING - old StarDist extension: per-tile normalisation used (update the extension)'
            sdBuilder = sdBuilder.normalizePercentiles(1, 99)
        }
    }
    def stardist = sdBuilder
        .pixelSize(num('stardistPixelSizeUm'))
        .cellExpansion(num('stardistCellExpansionUm'))
        .cellConstrainScale(1.5)
        .measureShape()
        .measureIntensity()
        .includeProbability(true)
        .build()
    try {
        stardist.detectObjects(getCurrentImageData(), annotations)
    } finally {
        stardist.close()
    }
    println name + ': StarDist detection done'
} else if (detector == 'existing') {
    println name + ': using the nuclei already in the annotations (no detection run)'
} else {
    throw new IllegalArgumentException("dapiDetector must be 'stardist' or 'existing', not '" + detector + "'")
}

// Detectors that output plain nucleus outlines (not cell objects): turn each into a cell whose
// nucleus is that outline, so everything below works the same for every detector.
annotations.each { a ->
    def plain = a.getChildObjects().findAll { it.isDetection() && !(it instanceof PathCellObject) }.toList()
    if (!plain)
        return
    def made = plain.collect { d ->
        def c = PathObjects.createCellObject(d.getROI(), d.getROI(), null, null)
        d.getMeasurements().each { k, v -> try { c.getMeasurementList().put(k, v as double) } catch (e) { } }
        c
    }
    removeObjects(plain, true)
    a.addChildObjects(made)
    println name + ' ' + a.getPathClass() + ': ' + made.size() + ' nucleus detections converted to cells'
}
fireHierarchyUpdate()

def cellsByAnn = [:]
annotations.each { a -> cellsByAnn[a] = a.getChildObjects().findAll { it instanceof PathCellObject }.toList() }

// Cell detection can remove annotations nested inside the annotation it runs in.
// Put back any artifact annotation that disappeared.
def present = getAnnotationObjects() as Set
def restored = []
artifactAnnotations.eachWithIndex { a, i ->
    if (!present.contains(a)) {
        def b = artifactBackup[i]
        def o = PathObjects.createAnnotationObject(b.roi, b.cls)
        if (b.name)
            o.setName(b.name)
        restored << o
    }
}
if (restored) {
    addObjects(restored)
    println name + ': restored ' + restored.size() + ' artifact annotation(s) removed by cell detection'
}

def putM = { ml, String k, double v ->
    try { ml.put(k, v) } catch (MissingMethodException e) { ml.putMeasurement(k, v) }
}
def sv = Locale.forLanguageTag('sv-SE')
def f2 = { double x -> Double.isNaN(x) ? 'NA' : String.format(Locale.US, '%.2f', x) }

// ---- 2-5. Measure every DAPI cell, per hemisphere ---------------------------------
println name + ': mode = ' + MODE
def validCells = [:]       // per annotation: cells that are analysed (not artifact-excluded)
def excludedCells = []
def res = [:]
annotations.each { ann ->
    validCells[ann] = []
    def r = [dapi: 0, dapiRejected: 0, cfos: 0, mch: 0, dbl: 0, manualExcluded: 0, autoExcluded: 0,
             autoFlagged: 0, autoExcludedAreaUm2: 0.0d]
    res[ann] = r
    def aroi = ann.getROI()
    def cells = cellsByAnn[ann]
    int n = cells.size()
    if (n == 0) {
        println name + ' ' + ann.getPathClass() + ': no DAPI cells detected'
        return
    }

    // Read every channel of this hemisphere once, at analysisPixelSizeUm
    double padUm = Math.max(num('backgroundRingUm'), num('mcherryShapeRadiusUm')) + 10.0d
    int padPx = (int) Math.ceil(padUm / pw)
    int rx  = Math.max(0, (int) Math.floor(aroi.getBoundsX()) - padPx)
    int ry  = Math.max(0, (int) Math.floor(aroi.getBoundsY()) - padPx)
    int rx2 = Math.min(server.getWidth(),  (int) Math.ceil(aroi.getBoundsX() + aroi.getBoundsWidth())  + padPx)
    int ry2 = Math.min(server.getHeight(), (int) Math.ceil(aroi.getBoundsY() + aroi.getBoundsHeight()) + padPx)
    double down = Math.max(1.0d, num('analysisPixelSizeUm') / pw)
    def raster = server.readRegion(RegionRequest.createInstance(server.getPath(), down, rx, ry, rx2 - rx, ry2 - ry)).getRaster()
    int w = raster.getWidth()
    int h = raster.getHeight()
    int nb = raster.getNumBands()
    if (nb != channelNames.size())
        throw new IllegalStateException(name + ': ' + channelNames.size() + ' channels in the metadata but ' + nb + ' in the pixels')
    double sx = (rx2 - rx) / (double) w       // full-resolution pixels per analysis pixel
    double sy = (ry2 - ry) / (double) h
    double umX = pw * sx                       // microns per analysis pixel
    double umY = ph * sy
    float[][] chans = new float[nb][]
    for (int b = 0; b < nb; b++)
        chans[b] = raster.getSamples(0, 0, w, h, b, (float[]) null)

    // Paint ROIs into label images: pixel value = cell number (0 = no cell)
    def paint = { List rois, boolean labels ->
        def bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        def g = bi.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
        g.scale(1.0d / sx, 1.0d / sy)
        g.translate(-1.0d * rx, -1.0d * ry)
        rois.eachWithIndex { roi, i ->
            g.setColor(new Color(labels ? i + 1 : 1))
            g.fill(roi.getShape())
        }
        g.dispose()
        CellSignal.lowBits(((DataBufferInt) bi.getRaster().getDataBuffer()).getData())
    }
    def nucRois  = cells.collect { it.getNucleusROI() ?: it.getROI() }
    int[] nucLab  = paint(nucRois, true)
    int[] cellLab = paint(cells.collect { it.getROI() }, true)
    boolean[] artMask = artifactAnnotations ? CellSignal.toMask(paint(artifactAnnotations.collect { it.getROI() }, false)) : new boolean[w * h]

    int[][] nl = CellSignal.pixelLists(nucLab, n)
    int[][] cl = CellSignal.pixelLists(cellLab, n)
    double[] ncx = new double[n]      // nucleus centroids in analysis pixels
    double[] ncy = new double[n]
    for (int i = 0; i < n; i++) {
        ncx[i] = (nucRois[i].getCentroidX() - rx) / sx
        ncy[i] = (nucRois[i].getCentroidY() - ry) / sy
    }
    int smoothR = settings.smoothingRadiusPx as int
    // Soma region for mCherry: nucleus grown by mcherrySomaUm, split between neighbours (Voronoi)
    int[] somaLab = CellSignal.expandLabels(nucLab, w, h, Math.max(1, (int) Math.round(num('mcherrySomaUm') / umX)))
    int[][] sl = CellSignal.pixelLists(somaLab, n)
    int[][] bb = CellSignal.bboxes(somaLab, w, h, n)
    int ringPx = Math.max(1, (int) Math.round(num('backgroundRingUm') / umX))
    // ring[c] = local background (percentile) of channel c; ring[nb + c] = ring median.
    // The ring leaves out the cell's own soma region and every nucleus.
    double[] pcts = new double[nb]
    for (int c = 0; c < nb; c++)
        pcts[c] = c == cfosIndex ? num('cfosBackgroundPercentile') : (c == mchIndex ? num('mcherryBackgroundPercentile') : num('backgroundPercentile'))
    double[][] ring = CellSignal.ringStats(chans, w, h, nucLab, somaLab, bb, n, ringPx, pcts, settings.minRingPixels as int)

    // ---- 1b. Is each DAPI detection a real nucleus?
    double[] dVal = CellSignal.medianOver(chans[dapiIndex], nl[0], nl[1], n)
    double[] dAbove = new double[n]
    double[] dContrast = new double[n]
    double dapiOff = num('dapiCameraOffset')
    if (dapiOff < 0)
        dapiOff = CellSignal.percentile(chans[dapiIndex], 0.001d)
    double[][] dShell = CellSignal.shellMedian(chans[dapiIndex], w, h, nucLab, nucLab, nl[0], nl[1], n,
        (int) Math.round(num('dapiShellGapUm') / umX), Math.max(1, (int) Math.round(num('dapiShellWidthUm') / umX)))
    double[] dEdge = new double[n]
    double[] dArea = new double[n]
    double[] nucRad = new double[n]
    double[] solidity = new double[n]
    for (int i = 0; i < n; i++) {
        dAbove[i] = dVal[i] - ring[dapiIndex][i]
        // camera offset removed first, so the ratio reflects light, not the camera's zero level
        dContrast[i] = (dVal[i] - dapiOff) / Math.max(1.0d, ring[nb + dapiIndex][i] - dapiOff)   // floor set below
        // no signal above background at all -> -2 (fails the focus test); no shell pixels -> NaN (not tested)
        dEdge[i] = !(dAbove[i] > 0) ? -2.0d : (Double.isNaN(dShell[0][i]) ? Double.NaN :
            Math.max(-2.0d, Math.min(2.0d, (dVal[i] - dShell[0][i]) / dAbove[i])))
        nucRad[i] = Math.sqrt((nl[0][i + 1] - nl[0][i]) / Math.PI)
        dArea[i] = nucRois[i].getScaledArea(pw, ph)
        try {
            def geom = nucRois[i].getGeometry()
            double hull = geom.convexHull().getArea()
            solidity[i] = hull > 0 ? geom.getArea() / hull : Double.NaN
        } catch (Exception e) {
            solidity[i] = Double.NaN
        }
    }
    def aboveVals = (0..<n).collect { dAbove[it] }.findAll { !Double.isNaN(it) }.sort()
    double medAbove = aboveVals ? aboveVals[aboveVals.size().intdiv(2)] : Double.NaN
    double[] dRel = new double[n]     // brightness relative to the hemisphere's median nucleus
    for (int i = 0; i < n; i++)
        dRel[i] = medAbove > 0 ? dAbove[i] / medAbove : Double.NaN
    // Where the surroundings are black (ring ~ camera offset) the contrast ratio divides by ~0 and
    // becomes huge even for a dark object. Floor the denominator at 10% of the median nucleus.
    for (int i = 0; i < n; i++)
        dContrast[i] = (dVal[i] - dapiOff) / Math.max(Math.max(1.0d, 0.1d * (medAbove > 0 ? medAbove : 0.0d)), ring[nb + dapiIndex][i] - dapiOff)
    double[][] halo = CellSignal.haloStats(chans[dapiIndex], w, nl[0], nl[1], n, ncx, ncy, nucRad, dAbove, ring[dapiIndex], num('dapiHaloGapUm') / umX)
    boolean[] dapiRej = new boolean[n]
    def rejWhy = new String[n]
    for (int i = 0; i < n; i++) {
        if (num('dapiMaxAreaUm2') > 0 && dArea[i] > num('dapiMaxAreaUm2'))
            rejWhy[i] = 'DAPI rejected: too large (merged / blurred blob)'
        else if (num('dapiMinAreaUm2') > 0 && dArea[i] < num('dapiMinAreaUm2'))
            rejWhy[i] = 'DAPI rejected: too small (fragment / debris)'
        else if (num('dapiMinRelBrightness') > 0 && !ge(dRel[i], num('dapiMinRelBrightness')))
            rejWhy[i] = 'DAPI rejected: too dim (dark gap between nuclei, not a nucleus)'
        else if (num('dapiMinContrast') > 0 && !ge(dContrast[i], num('dapiMinContrast')))
            rejWhy[i] = 'DAPI rejected: barely brighter than surroundings'
        else if (num('dapiMinSolidity') > 0 && !Double.isNaN(solidity[i]) && solidity[i] < num('dapiMinSolidity') &&
                 (num('dapiShapeOnlyIfDimmerThan') <= 0 || !ge(dRel[i], num('dapiShapeOnlyIfDimmerThan'))))
            rejWhy[i] = 'DAPI rejected: dim and crescent / irregular shape'
        else if (num('dapiHaloMaxRatio') > 0 && ge(num('dapiHaloMaxRatio'), halo[0][i]) && le(halo[1][i], num('dapiHaloMaxFarRetention')))
            rejWhy[i] = 'DAPI rejected: glow of a brighter touching nucleus'
        else if (num('dapiMinEdgeDrop') > 0 && !Double.isNaN(dEdge[i]) && dEdge[i] < num('dapiMinEdgeDrop'))
            rejWhy[i] = 'DAPI rejected: out of focus (soft edge)'
        dapiRej[i] = rejWhy[i] != null
    }
    // Tuning help: distributions over ALL detections (before rejection), so the cut-offs can be set
    println name + ' ' + ann.getPathClass() + ': DAPI camera offset used ' + String.format(Locale.US, '%.0f', dapiOff) +
            (num('dapiCameraOffset') < 0 ? ' (estimated)' : ' (set)') + '; ' + n + ' detections'
    [['DAPI contrast', dContrast], ['DAPI edge drop', dEdge], ['DAPI nucleus area um2', dArea], ['DAPI brightness vs median nucleus', dRel]].each { lab, arr ->
        def s2 = (0..<n).collect { (arr as double[])[it] }.findAll { !Double.isNaN(it) }.sort()
        if (s2) {
            def pq = { double p -> f2(s2[Math.min(s2.size() - 1, (int) Math.floor(p * s2.size()))] as double) }
            println '    ' + lab + ' (all detections):  p05 ' + pq(0.05d) + '  p10 ' + pq(0.10d) + '  p50 ' + pq(0.50d) + '  p90 ' + pq(0.90d)
        }
    }

    // ---- 2-4. The same four tests for cFos (region = nucleus) and mCherry (region = soma)
    def runMarker = { int chIndex, String key, int[][] lists, int[] regionLab ->
        double above = num(key + 'MinAboveBackground')
        float[] smooth = CellSignal.boxSmooth(chans[chIndex], w, h, smoothR)
        double[] value = CellSignal.medianOver(chans[chIndex], lists[0], lists[1], n)
        double[] bg = ring[chIndex]
        double[] cut = new double[n]
        for (int i = 0; i < n; i++)
            cut[i] = bg[i] + above                                  // NaN if no background
        double[] cov = CellSignal.coverage(chans[chIndex], lists[0], lists[1], n, cut)   // raw pixels, as the median
        double[][] sh = CellSignal.shellMedian(chans[chIndex], w, h, regionLab, nucLab, lists[0], lists[1], n,
            (int) Math.round(num(key + 'ShellGapUm') / umX), Math.max(1, (int) Math.round(num(key + 'ShellWidthUm') / umX)))
        double[] shell = sh[0]
        double[] edge = new double[n]
        boolean[] bright = new boolean[n]
        for (int i = 0; i < n; i++) {
            double inside = value[i] - bg[i]
            // clipped to [-2, 2]: for cells barely above background the ratio divides by ~0 and is
            // meaningless; positivity only uses cells >= MinAboveBackground, where it is stable
            edge[i] = inside > 0 ? Math.max(-2.0d, Math.min(2.0d, (value[i] - shell[i]) / inside)) : Double.NaN
            bright[i] = (MODE != 'rules' || !dapiRej[i]) && ge(value[i], cut[i])
        }
        // shape and centroid only for cells bright enough; other bright cells are hidden so a
        // positive neighbour does not distort this cell's shape or centroid
        double[][] shp = CellSignal.shape(smooth, w, h, regionLab, bright, ncx, ncy, cut, num(key + 'ShapeRadiusUm') / umX, bright)
        boolean[] centroidIn = new boolean[n]
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(shp[2][i]))
                continue
            int px = (int) Math.floor(shp[2][i])
            int py = (int) Math.floor(shp[3][i])
            centroidIn[i] = px >= 0 && py >= 0 && px < w && py < h && regionLab[py * w + px] == i + 1
        }
        boolean[] pos = new boolean[n]
        double minEdge = num(key + 'MinEdgeDrop')
        double maxElong = num(key + 'MaxElongation')
        for (int i = 0; i < n; i++) {
            boolean sharp = minEdge <= 0 || Double.isNaN(shell[i]) || ge(edge[i], minEdge)
            pos[i] = bright[i] && sharp && le(shp[1][i], maxElong) && centroidIn[i]
        }
        [value: value, bg: bg, cut: cut, cov: cov, edge: edge, shellMode: sh[1], bright: bright, elong: shp[1],
         offset: shp[0], centroidIn: centroidIn, pos: pos, minEdge: minEdge, maxElong: maxElong]
    }
    def CF = runMarker(cfosIndex, 'cfos', nl, nucLab)
    def MC = runMarker(mchIndex, 'mcherry', sl, somaLab)

    // ---- 5A. Manual artifact annotations
    double[] artFrac = CellSignal.maskFraction(artMask, cl[0], cl[1], n)
    boolean[] manualEx = new boolean[n]
    for (int i = 0; i < n; i++) {
        int px = (int) Math.floor(ncx[i])
        int py = (int) Math.floor(ncy[i])
        boolean centroidIn = px >= 0 && py >= 0 && px < w && py < h && artMask[py * w + px]
        manualEx[i] = centroidIn || ge(artFrac[i], num('artifactOverlapFraction'))
    }

    // ---- 5B. Automatic artifacts: local BACKGROUND (not the cell itself) far above the
    // hemisphere's typical background in several channels at once, in a group of cells.
    boolean[] autoSuspect = new boolean[n]
    if (autoMode != 'off') {
        def keep = (0..<n).findAll { !manualEx[it] && !dapiRej[it] }
        if (keep.size() >= 20) {
            int[] elevated = new int[n]
            for (int c = 0; c < nb; c++) {
                def vals = keep.collect { ring[c][it] }.findAll { !Double.isNaN(it) }.sort()
                if (vals.size() < 20)
                    continue
                double med = vals[vals.size().intdiv(2)]
                def dev = vals.collect { Math.abs(it - med) }.sort()
                double mad = Math.max(1.4826d * dev[dev.size().intdiv(2)], 1.0d)
                double limit = med + num('artifactMadK') * mad
                keep.each { i -> if (ring[c][i] > limit) elevated[i]++ }
            }
            def suspects = keep.findAll { elevated[it] >= (settings.artifactMinChannels as int) }
            double rUm = num('artifactClusterRadiusUm')
            suspects.each { i ->
                int near = suspects.count { j -> Math.hypot((ncx[i] - ncx[j]) * umX, (ncy[i] - ncy[j]) * umY) <= rUm }
                if (near >= (settings.artifactMinClusterCells as int))
                    autoSuspect[i] = true
            }
        } else {
            println name + ' ' + ann.getPathClass() + ': too few cells for automatic artifact detection'
        }
    }

    // ---- Classify every cell
    def fails = [:]
    def tally = { String k, boolean ok -> if (!ok) fails[k] = (fails[k] ?: 0) + 1 }
    def stats = ['cFos region median - background': [], 'mCherry region median - background': [],
                 'cFos edge drop (bright cells)': [], 'mCherry edge drop (bright cells)': [],
                 'cFos elongation (bright cells)': [], 'mCherry elongation (bright cells)': []]
    // Undefined values (e.g. shape when there is no signal above the cutoff) are NaN in rules mode.
    // In measure/classifier modes they are written as -99999, far outside the range of every
    // measurement (16-bit intensity differences are > -65536; edge drop is clipped to [-2, 2]),
    // because a trained classifier cannot use missing values reliably.
    def putV = { ml, String k, double v -> putM(ml, k, (MODE != 'rules' && Double.isNaN(v)) ? -99999.0d : v) }
    int[] shellCounts = new int[4]   // cFos normal / fallback, mCherry normal / fallback (bright cells)
    int[] noShell = new int[2]
    for (int i = 0; i < n; i++) {
        def cell = cells[i]
        def ml = cell.getMeasurementList()
        [[CF, 'cFos', 'nucleus'], [MC, 'mCherry', 'soma']].each { M, lab, region ->
            putV(ml, 'Custom: ' + lab + ' ' + region + ' median', M.value[i])
            putV(ml, 'Custom: ' + lab + ' local background', M.bg[i])
            putV(ml, 'Custom: ' + lab + ' median - background', M.value[i] - M.bg[i])
            putV(ml, 'Custom: ' + lab + ' cutoff', M.cut[i])
            putV(ml, 'Custom: ' + lab + ' ' + region + ' fraction above cutoff', M.cov[i])
            putV(ml, 'Custom: ' + lab + ' edge drop', M.edge[i])
            putV(ml, 'Custom: ' + lab + ' elongation', M.elong[i])
            putV(ml, 'Custom: ' + lab + ' centroid offset um', M.offset[i] * umX)
            putV(ml, 'Custom: ' + lab + ' centroid inside ' + region, M.centroidIn[i] ? 1.0d : 0.0d)
        }
        putV(ml, 'Custom: artifact overlap fraction', artFrac[i])
        putV(ml, 'Custom: artifact auto suspect', autoSuspect[i] ? 1.0d : 0.0d)
        putV(ml, 'Custom: DAPI contrast', dContrast[i])
        putV(ml, 'Custom: DAPI edge drop', dEdge[i])
        putV(ml, 'Custom: DAPI nucleus area um2', dArea[i])
        putV(ml, 'Custom: DAPI solidity', solidity[i])
        putV(ml, 'Custom: DAPI brightness vs median nucleus', dRel[i])
        putV(ml, 'Custom: DAPI halo brightness ratio', halo[0][i])
        putV(ml, 'Custom: DAPI halo far-side retention', halo[1][i])
        putV(ml, 'Custom: DAPI rule reject', dapiRej[i] ? 1.0d : 0.0d)
        try { ml.close() } catch (e) { }

        if (dapiRej[i] && MODE == 'rules') {
            cell.setPathClass(REJ_CELL)
            r.dapiRejected++
            fails[rejWhy[i]] = (fails[rejWhy[i]] ?: 0) + 1
            continue
        }
        // In dapi_qc, automatic artifact flags are routed to human review rather than silently
        // removed. Manual artifact annotations remain explicit exclusions in every mode.
        boolean excluded = manualEx[i] || (autoSuspect[i] && autoMode == 'exclude' && MODE != 'dapi_qc')
        if (excluded) {
            cell.setPathClass(EXCL_CELL)
            excludedCells << cell
            if (manualEx[i]) {
                r.manualExcluded++
            } else {
                r.autoExcluded++
                r.autoExcludedAreaUm2 += cell.getROI().getScaledArea(pw, ph)
            }
            continue
        }
        if (autoSuspect[i])
            r.autoFlagged++
        if (MODE != 'rules') {             // the classifier decides later
            validCells[ann] << cell
            if (MODE == 'measure')
                cell.setPathClass(null)
            continue
        }

        // Diagnostics: which of the four tests each marker fails (only for cells bright enough)
        [[CF, 'cFos', 'nucleus'], [MC, 'mCherry', 'soma']].each { M, lab, region ->
            tally(lab + ': 1 brightness - region median below cutoff', M.bright[i])
            if (M.bright[i]) {
                int mi = lab == 'cFos' ? 0 : 1
                if (Double.isNaN(M.shellMode[i])) noShell[mi]++
                else shellCounts[2 * mi + (int) M.shellMode[i]]++
                tally(lab + ': 2 sharp edge - rejected (out-of-focus glow / haze)', M.minEdge <= 0 || Double.isNaN(M.edge[i]) || ge(M.edge[i], M.minEdge))
                tally(lab + ': 3 round shape - rejected (elongated, fibre-like)', le(M.elong[i], M.maxElong))
                tally(lab + ': 4 centroid - rejected (signal centre outside the ' + region + ')', M.centroidIn[i])
                stats[lab + ' edge drop (bright cells)'] << M.edge[i]
                stats[lab + ' elongation (bright cells)'] << M.elong[i]
            }
            stats[lab + ' region median - background'] << M.value[i] - M.bg[i]
        }

        boolean cfPos = CF.pos[i]
        boolean mPos = MC.pos[i]
        r.dapi++
        if (cfPos) r.cfos++
        if (mPos) r.mch++
        if (cfPos && mPos) {
            r.dbl++
            cell.setPathClass(DBL_CELL)
        } else if (cfPos) {
            cell.setPathClass(CFOS_CELL)
        } else if (mPos) {
            cell.setPathClass(MCH_CELL)
        } else {
            cell.setPathClass(NEG_CELL)
        }
    }

    // Area actually analysed: annotation minus manual artifacts minus auto-excluded cells
    double areaUm2 = aroi.getScaledArea(pw, ph)
    double manualArtUm2 = 0
    if (artifactAnnotations) {
        try {
            def union = artifactAnnotations.collect { it.getROI().getGeometry() }.inject { a, b -> a.union(b) }
            manualArtUm2 = aroi.getGeometry().intersection(union).getArea() * pw * ph
        } catch (Exception e) {
            println name + ': WARNING - could not compute the artifact area: ' + e.getMessage()
        }
    }
    r.area = areaUm2
    r.analysedArea = Math.max(0.0d, areaUm2 - manualArtUm2 - r.autoExcludedAreaUm2)

    if (MODE != 'rules') {
        println name + ' ' + ann.getPathClass() + ': ' + validCells[ann].size() + ' cells measured, ' +
                r.manualExcluded + ' manual + ' + r.autoExcluded + ' automatic artifact exclusions'
        return
    }
    println name + ' ' + ann.getPathClass() + ': ' + r.dapi + ' DAPI cells analysed (' + r.dapiRejected + ' detections rejected as not a nucleus), ' + r.cfos + ' cFos+, ' +
            r.mch + ' mCherry+, ' + r.dbl + ' double, ' +
            r.manualExcluded + ' manual + ' + r.autoExcluded + ' automatic artifact exclusions' +
            (r.autoFlagged ? ', ' + r.autoFlagged + ' flagged' : '')
    println '    Edge test shell (bright cells): cFos ' + shellCounts[0] + ' normal, ' + shellCounts[1] + ' fallback (other nuclei only), ' +
            noShell[0] + ' not measurable; mCherry ' + shellCounts[2] + ' normal, ' + shellCounts[3] + ' fallback, ' + noShell[1] + ' not measurable'
    println '    Cells failing each test (a cell can fail several):'
    fails.sort { -it.value }.each { k, v -> println '      ' + v + '  ' + k }
    stats.each { k, vals ->
        def s = vals.findAll { !Double.isNaN(it as double) }.sort()
        if (s.isEmpty())
            return
        def pc = { double p -> f2(s[Math.min(s.size() - 1, (int) Math.floor(p * s.size()))] as double) }
        println '    ' + k + ':  p10 ' + pc(0.10d) + '  p50 ' + pc(0.50d) + '  p90 ' + pc(0.90d) + '  p99 ' + pc(0.99d)
    }
}
fireHierarchyUpdate()

// ---- DAPI-only quality classifier: provisional count / ignore / review ----------------
// This is a separate review stage. It does not use marker intensity to decide whether an object
// is a nucleus, and it does not run the legacy DAPI gates as hard rejections.
if (MODE == 'dapi_qc') {
    def qcModelFile = new File(buildFilePath(PROJECT_BASE_DIR, 'models', DAPI_QC_MODEL_FILE))
    def qcClassifier = ObjectClassifiers.readClassifier(qcModelFile.toPath())
    def qcCandidates = annotations.collectMany { validCells[it] ?: [] }
    if (qcCandidates.isEmpty())
        throw new IllegalStateException(name + ': no eligible DAPI detections were available to classify')

    def dapiQcFeatures = [
        'Detection probability',
        'Custom: DAPI nucleus area um2',
        'Custom: DAPI solidity',
        'Custom: DAPI brightness vs median nucleus',
        'Custom: DAPI contrast',
        'Custom: DAPI edge drop',
        'Custom: DAPI halo brightness ratio',
        'Custom: DAPI halo far-side retention',
        'Nucleus: DAPI: Mean',
        'Nucleus: DAPI: Median',
        'Nucleus: DAPI: Min',
        'Nucleus: DAPI: Max',
        'Nucleus: DAPI: Std.Dev.'
    ]
    def missingFeatures = []
    qcCandidates.each { c ->
        dapiQcFeatures.each { feature ->
            double value = c.getMeasurementList().get(feature)
            if (!Double.isFinite(value)) missingFeatures << feature
        }
    }
    if (missingFeatures)
        throw new IllegalStateException(name + ': V4 DAPI measurements are missing or non-finite: ' +
            missingFeatures.unique().join(', ') + '. Do not interpret this run; use StarDist with intensity measurements.')

    // OpenCV's winning-class agreement is useful for triage, but is not a calibrated probability.
    qcClassifier.classifyObjects(getCurrentImageData(), qcCandidates, true)
    def qcCounts = []
    def qcCellRows = ['Image;Region;Cell_ID;X_px;Y_px;Nucleus_area_um2;Raw_prediction;Native_class_score;QC_state;Review_reason;Automatic_artifact_flag;Legacy_DAPI_rule_flag;Analysis_version']
    def qcReviewRows = ['Image;Region;Cell_ID;X_px;Y_px;Raw_prediction;Native_class_score;Review_reason;Analysis_version']
    def qcArtifactRows = ['Image;Region;Cell_ID;X_px;Y_px;Artifact_state;Area_um2;Analysis_version']
    def qfmt = { double v, int digits -> Double.isFinite(v) ? String.format(Locale.US, '%.' + digits + 'f', v) : 'NA' }
    annotations.each { ann ->
        def regionCells = validCells[ann] ?: []
        int nCount = 0, nIgnore = 0, nReview = 0, nAutoArtifact = 0
        regionCells.each { cell ->
            String raw = cell.getPathClass()?.toString()
            double score = cell.getClassProbability()
            if (!(raw in ['DAPI_count', 'DAPI_ignore']))
                throw new IllegalStateException(name + ' ' + ann.getPathClass() + ': V4 returned unexpected class ' + raw)
            if (!Double.isFinite(score) || score < 0.0d || score > 1.0d)
                throw new IllegalStateException(name + ' ' + ann.getPathClass() + ': V4 returned an invalid class score for ' + cell.getID())

            def ml = cell.getMeasurementList()
            double artifactFlagValue = ml.get('Custom: artifact auto suspect')
            boolean artifactFlag = Double.isFinite(artifactFlagValue) && artifactFlagValue >= 0.5d
            boolean weakAgreement = score < num('dapiQcReviewAgreement')
            def reasons = []
            if (weakAgreement) reasons << 'weak_classifier_agreement'
            if (artifactFlag) reasons << 'automatic_artifact_flag'
            String state = !reasons.isEmpty() ? 'review' : (raw == 'DAPI_count' ? 'count' : 'ignore')
            double dapiRuleFlag = ml.get('Custom: DAPI rule reject')
            ml.put('DAPI QC: native class score', score)
            ml.put('DAPI QC: count vote', raw == 'DAPI_count' ? score : 1.0d - score)
            ml.put('DAPI QC: automatic review', state == 'review' ? 1.0d : 0.0d)
            try { ml.close() } catch (e) { }
            cell.getMetadata().put('DAPI.qc.model', 'DAPI_quality_corrected_reference_v4')
            cell.getMetadata().put('DAPI.qc.raw_prediction', raw)
            cell.getMetadata().put('DAPI.qc.native_class_score', Double.toString(score))
            cell.getMetadata().put('DAPI.qc.automatic_state', state)
            cell.getMetadata().put('DAPI.qc.review_reason', reasons.join('+'))
            cell.getMetadata().put('DAPI.qc.policy', 'review if native class score < ' + num('dapiQcReviewAgreement') + ' or artifact flag is set')
            cell.setPathClass(state == 'count' ? DAPI_QC_COUNT : state == 'ignore' ? DAPI_QC_IGNORE : DAPI_QC_REVIEW)

            if (state == 'count') nCount++
            else if (state == 'ignore') nIgnore++
            else nReview++
            if (artifactFlag) nAutoArtifact++
            def nr = cell.getNucleusROI() ?: cell.getROI()
            double area = nr.getScaledArea(pw, ph)
            String x = qfmt(nr.getCentroidX(), 2), y = qfmt(nr.getCentroidY(), 2)
            String prefix = [name, ann.getPathClass().toString(), cell.getID().toString(), x, y, qfmt(area, 2), raw,
                qfmt(score, 4), state, reasons.join('+'), artifactFlag ? '1' : '0',
                qfmt(dapiRuleFlag, 0), ANALYSIS_VERSION].join(';')
            qcCellRows << prefix
            if (state == 'review')
                qcReviewRows << [name, ann.getPathClass().toString(), cell.getID().toString(), x, y, raw,
                    qfmt(score, 4), reasons.join('+'), ANALYSIS_VERSION].join(';')
        }
        def regionExcluded = excludedCells.findAll { it.getParent() == ann }
        regionExcluded.each { cell ->
            def nr = cell.getNucleusROI() ?: cell.getROI()
            qcArtifactRows << [name, ann.getPathClass().toString(), cell.getID().toString(),
                qfmt(nr.getCentroidX(), 2), qfmt(nr.getCentroidY(), 2), 'manual_artifact_annotation',
                qfmt(nr.getScaledArea(pw, ph), 2), ANALYSIS_VERSION].join(';')
            qcCellRows << [name, ann.getPathClass().toString(), cell.getID().toString(),
                qfmt(nr.getCentroidX(), 2), qfmt(nr.getCentroidY(), 2), qfmt(nr.getScaledArea(pw, ph), 2),
                'NA', 'NA', 'artifact_excluded', 'manual_artifact_annotation', '0', 'NA', ANALYSIS_VERSION].join(';')
        }
        double analysedAreaUm2 = (res[ann].analysedArea ?: 0.0d) as double
        double dapiCountPerMm2 = analysedAreaUm2 > 0 ? nCount / (analysedAreaUm2 / 1e6d) : Double.NaN
        double manualReviewPct = regionCells ? 100.0d * nReview / regionCells.size() : Double.NaN
        double totalRegionCandidates = regionCells.size() + regionExcluded.size()
        double manualArtifactPct = totalRegionCandidates > 0 ? 100.0d * regionExcluded.size() / totalRegionCandidates : Double.NaN
        double automaticArtifactPct = regionCells ? 100.0d * nAutoArtifact / regionCells.size() : Double.NaN
        qcCounts << [name, ann.getPathClass().toString(), regionCells.size() + regionExcluded.size(), nCount,
            nIgnore, nReview, regionExcluded.size(), nAutoArtifact, qfmt(dapiCountPerMm2, 1),
            qfmt(manualReviewPct, 1), qfmt(manualArtifactPct, 1), qfmt(automaticArtifactPct, 1),
            'DAPI_quality_corrected_reference_v4', qfmt(num('dapiQcReviewAgreement'), 2),
            settingsSource, ANALYSIS_VERSION].join(';')
        println name + ' ' + ann.getPathClass() + ': provisional DAPI QC ' + nCount + ' count, ' + nIgnore +
            ' ignore, ' + nReview + ' review; ' + regionExcluded.size() + ' manual artifact exclusions'
    }

    def qcOutDir = preparation.qcOutput.toFile()
    def qcRegionDir = new File(qcOutDir, 'regions')
    def qcCellDir = new File(qcOutDir, 'cells')
    def qcReviewDir = new File(qcOutDir, 'review')
    def qcArtifactDir = new File(qcOutDir, 'artifacts')
    [qcRegionDir, qcCellDir, qcReviewDir, qcArtifactDir].each { it.mkdirs() }
    String safeName = name.replaceAll('[\\\\/:*?"<>|]', '_')
    String qcSummaryHeader = 'Image;Region;Detected_candidates;Automatic_count;Automatic_ignore;Manual_review;Manual_artifact_excluded;Automatic_artifact_flagged;DAPI_count_per_mm2;Manual_review_percent;Manual_artifact_percent;Automatic_artifact_flag_percent;Quality_model;Review_agreement_cutoff;Settings_source;Analysis_version'
    new File(qcRegionDir, safeName + '.csv').setText(qcSummaryHeader + '\n' + qcCounts.join('\n') + '\n', 'UTF-8')
    new File(qcCellDir, safeName + '.csv').setText(qcCellRows.join('\n') + '\n', 'UTF-8')
    new File(qcReviewDir, safeName + '.csv').setText(qcReviewRows.join('\n') + '\n', 'UTF-8')
    new File(qcArtifactDir, safeName + '.csv').setText(qcArtifactRows.join('\n') + '\n', 'UTF-8')
    def allRegionRows = qcRegionDir.listFiles().findAll { it.name.endsWith('.csv') }.sort { it.name }.collectMany { f ->
        def lines = f.readLines('UTF-8')
        lines.size() > 1 ? lines.drop(1).findAll { it.endsWith(';' + ANALYSIS_VERSION) } : []
    }
    new File(qcOutDir, 'summary.csv').setText(qcSummaryHeader + '\n' + allRegionRows.join('\n') + '\n', 'UTF-8')
    fireHierarchyUpdate()
    println 'DAPI QC summary: ' + new File(qcOutDir, 'summary.csv').getAbsolutePath()
    println 'Per-cell classifications: ' + qcCellDir.getAbsolutePath()
    println 'Manual review list: ' + qcReviewDir.getAbsolutePath()
    println 'Reminder: native class score is not a calibrated probability; review labels are not training labels.'
    return
}

println name + ': nucleus and fluorescence measurements are ready for review.'

class CellSignal {

    // Values of v where the mask byte is non-zero
    static float[] selectMasked(float[] v, byte[] m) {
        int c = 0;
        for (int k = 0; k < m.length; k++) if (m[k] != 0) c++;
        float[] out = new float[c];
        int j = 0;
        for (int k = 0; k < m.length; k++) if (m[k] != 0) { out[j] = v[k]; j++; }
        return out;
    }

    // Percentiles (0-100) of all values in several arrays together (NaN if there are none)
    static double[] percentilesOf(List<float[]> parts, double[] ps) {
        int total = 0;
        for (float[] p : parts) total += p.length;
        float[] all = new float[total];
        int o = 0;
        for (float[] p : parts) { System.arraycopy(p, 0, all, o, p.length); o += p.length; }
        java.util.Arrays.sort(all);
        double[] out = new double[ps.length];
        for (int i = 0; i < ps.length; i++)
            out[i] = total == 0 ? Double.NaN : (double) all[(int) Math.min(total - 1, Math.floor(ps[i] / 100.0d * total))];
        return out;
    }

    // One percentile (fraction 0-1) of an array
    static double percentile(float[] v, double p) {
        if (v.length == 0) return Double.NaN;
        float[] c = v.clone();
        java.util.Arrays.sort(c);
        return (double) c[(int) Math.min(c.length - 1, Math.floor(p * c.length))];
    }

    // Keep the low 24 bits (the label painted as an RGB colour), in place.
    static int[] lowBits(int[] d) {
        for (int k = 0; k < d.length; k++) d[k] = d[k] & 0xFFFFFF;
        return d;
    }

    // Non-zero pixels of a painted image as a boolean mask.
    static boolean[] toMask(int[] d) {
        boolean[] m = new boolean[d.length];
        for (int k = 0; k < d.length; k++) m[k] = (d[k] & 0xFFFFFF) != 0;
        return m;
    }

    // Grow every nucleus label outwards by up to dPx pixels into unlabelled pixels; each pixel goes
    // to the NEAREST nucleus (Voronoi split), so soma regions never overlap. Distances use the
    // 3-4 chamfer metric, which approximates Euclidean distance within ~6% (no square/diagonal bias).
    static int[] expandLabels(int[] lab, int w, int h, int dPx) {
        int inf = 1 << 29;
        int[] out = lab.clone();
        int[] d = new int[lab.length];
        for (int k = 0; k < lab.length; k++) d[k] = lab[k] > 0 ? 0 : inf;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int k = y * w + x;
                if (x > 0 && d[k - 1] + 3 < d[k]) { d[k] = d[k - 1] + 3; out[k] = out[k - 1]; }
                if (y > 0) {
                    int u = k - w;
                    if (d[u] + 3 < d[k]) { d[k] = d[u] + 3; out[k] = out[u]; }
                    if (x > 0 && d[u - 1] + 4 < d[k]) { d[k] = d[u - 1] + 4; out[k] = out[u - 1]; }
                    if (x < w - 1 && d[u + 1] + 4 < d[k]) { d[k] = d[u + 1] + 4; out[k] = out[u + 1]; }
                }
            }
        }
        for (int y = h - 1; y >= 0; y--) {
            for (int x = w - 1; x >= 0; x--) {
                int k = y * w + x;
                if (x < w - 1 && d[k + 1] + 3 < d[k]) { d[k] = d[k + 1] + 3; out[k] = out[k + 1]; }
                if (y < h - 1) {
                    int u = k + w;
                    if (d[u] + 3 < d[k]) { d[k] = d[u] + 3; out[k] = out[u]; }
                    if (x < w - 1 && d[u + 1] + 4 < d[k]) { d[k] = d[u + 1] + 4; out[k] = out[u + 1]; }
                    if (x > 0 && d[u - 1] + 4 < d[k]) { d[k] = d[u - 1] + 4; out[k] = out[u - 1]; }
                }
            }
        }
        int lim = 3 * dPx;
        for (int k = 0; k < lab.length; k++) if (lab[k] == 0 && d[k] > lim) out[k] = 0;
        return out;
    }

    // Per-label pixel lists. out[0] = start offsets (n+1), out[1] = pixel indices.
    static int[][] pixelLists(int[] lab, int n) {
        int[] count = new int[n + 1];
        for (int k = 0; k < lab.length; k++) {
            int l = lab[k];
            if (l > 0 && l <= n) count[l - 1]++;
        }
        int[] start = new int[n + 1];
        for (int i = 0; i < n; i++) start[i + 1] = start[i] + count[i];
        int[] fill = new int[n];
        int[] pix = new int[start[n]];
        for (int k = 0; k < lab.length; k++) {
            int l = lab[k];
            if (l > 0 && l <= n) {
                pix[start[l - 1] + fill[l - 1]] = k;
                fill[l - 1]++;
            }
        }
        int[][] out = new int[2][];
        out[0] = start;
        out[1] = pix;
        return out;
    }

    // Bounding boxes per label: out[0]=minX, out[1]=maxX, out[2]=minY, out[3]=maxY (-1 if empty)
    static int[][] bboxes(int[] lab, int w, int h, int n) {
        int[][] bb = new int[4][n];
        for (int i = 0; i < n; i++) { bb[0][i] = Integer.MAX_VALUE; bb[1][i] = -1; bb[2][i] = Integer.MAX_VALUE; bb[3][i] = -1; }
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int l = lab[row + x];
                if (l > 0 && l <= n) {
                    int i = l - 1;
                    if (x < bb[0][i]) bb[0][i] = x;
                    if (x > bb[1][i]) bb[1][i] = x;
                    if (y < bb[2][i]) bb[2][i] = y;
                    if (y > bb[3][i]) bb[3][i] = y;
                }
            }
        }
        return bb;
    }

    // Separable box filter of radius r (r = 0 returns the input). Reduces pixel noise
    // before per-pixel coverage and shape measurements.
    static float[] boxSmooth(float[] a, int w, int h, int r) {
        if (r <= 0) return a;
        float[] tmp = new float[a.length];
        float[] out = new float[a.length];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                double s = 0;
                int c = 0;
                int xa = Math.max(0, x - r);
                int xb = Math.min(w - 1, x + r);
                for (int xx = xa; xx <= xb; xx++) { s += a[row + xx]; c++; }
                tmp[row + x] = (float) (s / c);
            }
        }
        for (int y = 0; y < h; y++) {
            int ya = Math.max(0, y - r);
            int yb = Math.min(h - 1, y + r);
            for (int x = 0; x < w; x++) {
                double s = 0;
                int c = 0;
                for (int yy = ya; yy <= yb; yy++) { s += tmp[yy * w + x]; c++; }
                out[y * w + x] = (float) (s / c);
            }
        }
        return out;
    }

    // Median value per label over its pixel list (NaN if empty). Robust to a few bright
    // puncta (e.g. lipofuscin granules) that would inflate the mean.
    static double[] medianOver(float[] v, int[] start, int[] pix, int n) {
        double[] m = new double[n];
        int maxLen = 1;
        for (int i = 0; i < n; i++) maxLen = Math.max(maxLen, start[i + 1] - start[i]);
        float[] buf = new float[maxLen];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) { m[i] = Double.NaN; continue; }
            int k = 0;
            for (int j = a; j < b; j++) { buf[k] = v[pix[j]]; k++; }
            java.util.Arrays.sort(buf, 0, k);
            m[i] = buf[(int) Math.floor(0.5d * (k - 1))];
        }
        return m;
    }

    // Mean value per label over its pixel list (NaN if the label has no pixels)
    static double[] meanOver(float[] v, int[] start, int[] pix, int n) {
        double[] m = new double[n];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) { m[i] = Double.NaN; continue; }
            double s = 0;
            for (int j = a; j < b; j++) s += v[pix[j]];
            m[i] = s / (b - a);
        }
        return m;
    }

    // Mean value inside a small disk of radius rPx around (cx, cy), using only pixels of
    // the cell's own label (so a neighbouring nucleus never contributes). NaN if empty.
    static double[] diskMean(float[] v, int w, int h, int[] lab, double[] cx, double[] cy, double rPx) {
        int n = cx.length;
        double[] out = new double[n];
        double r2 = rPx * rPx;
        for (int i = 0; i < n; i++) {
            int x0 = Math.max(0, (int) Math.floor(cx[i] - rPx));
            int x1 = Math.min(w - 1, (int) Math.ceil(cx[i] + rPx));
            int y0 = Math.max(0, (int) Math.floor(cy[i] - rPx));
            int y1 = Math.min(h - 1, (int) Math.ceil(cy[i] + rPx));
            double s = 0;
            int c = 0;
            for (int y = y0; y <= y1; y++) {
                double dy = y + 0.5d - cy[i];
                for (int x = x0; x <= x1; x++) {
                    double dx = x + 0.5d - cx[i];
                    int k = y * w + x;
                    if (dx * dx + dy * dy <= r2 && lab[k] == i + 1) {
                        s += v[k];
                        c++;
                    }
                }
            }
            out[i] = c == 0 ? Double.NaN : s / c;
        }
        return out;
    }

    // Halo test for false nuclei. For each object, find the brightest touching object
    // (centroids closer than rad[i] + rad[j] + gapPx). Returns
    //   out[0][i] = above[i] / above[brightest touching neighbour] (NaN if none is brighter)
    //   out[1][i] = far-side retention: (median of the object's 30% of pixels FARTHEST from that
    //               neighbour - bg[i]) / above[i]. A glow fades to background away from the
    //               bright nucleus (low, ~0-0.3); a real nucleus stays bright across (~0.8-1).
    static double[][] haloStats(float[] v, int w, int[] start, int[] pix, int n,
                                double[] cx, double[] cy, double[] rad, double[] above, double[] bg, double gapPx) {
        double[][] out = new double[2][n];
        int maxLen = 1;
        for (int i = 0; i < n; i++) maxLen = Math.max(maxLen, start[i + 1] - start[i]);
        double[] dist = new double[maxLen];
        double[] dsort = new double[maxLen];
        float[] far = new float[maxLen];
        for (int i = 0; i < n; i++) {
            out[0][i] = Double.NaN;
            out[1][i] = Double.NaN;
            if (Double.isNaN(above[i])) continue;
            int best = -1;
            double bestAbove = Double.NEGATIVE_INFINITY;
            for (int j = 0; j < n; j++) {
                if (j == i || Double.isNaN(above[j])) continue;
                double dx = cx[i] - cx[j];
                double dy = cy[i] - cy[j];
                double lim = rad[i] + rad[j] + gapPx;
                if (dx * dx + dy * dy <= lim * lim && above[j] > bestAbove) {
                    best = j;
                    bestAbove = above[j];
                }
            }
            if (best < 0 || bestAbove <= above[i] || bestAbove <= 0) continue;
            out[0][i] = above[i] / bestAbove;
            int a = start[i];
            int b = start[i + 1];
            int m = b - a;
            if (m < 5 || above[i] <= 0 || Double.isNaN(bg[i])) continue;
            for (int q = 0; q < m; q++) {
                int k = pix[a + q];
                int x = k % w;
                int y = Math.floorDiv(k, w);
                double ddx = x + 0.5d - cx[best];
                double ddy = y + 0.5d - cy[best];
                dist[q] = Math.sqrt(ddx * ddx + ddy * ddy);
                dsort[q] = dist[q];
            }
            java.util.Arrays.sort(dsort, 0, m);
            double thr = dsort[(int) Math.floor(0.7d * (m - 1))];
            int f = 0;
            for (int q = 0; q < m; q++) {
                if (dist[q] >= thr) { far[f] = v[pix[a + q]]; f++; }
            }
            java.util.Arrays.sort(far, 0, f);
            double farMedian = far[(int) Math.floor(0.5d * (f - 1))];
            out[1][i] = (farMedian - bg[i]) / above[i];
        }
        return out;
    }

    // Median of a thin shell just OUTSIDE each region: pixels between gapPx and gapPx+widthPx from the
    // region (3-4 chamfer distance, ~Euclidean), excluding pixels of any region in exclLab. If fewer
    // than 5 such pixels exist (dense tissue), the shell is taken again excluding only fallbackLab
    // (other nuclei). Returns out[0] = shell median (NaN if still < 5 pixels),
    // out[1] = 0 normal shell, 1 fallback shell, NaN no shell.
    static double[][] shellMedian(float[] v, int w, int h, int[] exclLab, int[] fallbackLab,
                                  int[] start, int[] pix, int n, int gapPx, int widthPx) {
        double[][] out = new double[2][n];
        int pad = gapPx + widthPx + 1;
        int inf = 1 << 29;
        int g3 = 3 * gapPx;
        int o3 = 3 * (gapPx + widthPx);
        for (int i = 0; i < n; i++) {
            out[0][i] = Double.NaN;
            out[1][i] = Double.NaN;
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) continue;
            int x0 = Integer.MAX_VALUE;
            int x1 = -1;
            int y0 = Integer.MAX_VALUE;
            int y1 = -1;
            for (int q = a; q < b; q++) {
                int k = pix[q];
                int x = k % w;
                int y = Math.floorDiv(k, w);
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
            }
            int bx0 = Math.max(0, x0 - pad);
            int bx1 = Math.min(w - 1, x1 + pad);
            int by0 = Math.max(0, y0 - pad);
            int by1 = Math.min(h - 1, y1 + pad);
            int bw = bx1 - bx0 + 1;
            int bh = by1 - by0 + 1;
            int[] d = new int[bw * bh];
            java.util.Arrays.fill(d, inf);
            for (int q = a; q < b; q++) {
                int k = pix[q];
                int x = k % w;
                int y = Math.floorDiv(k, w);
                d[(y - by0) * bw + (x - bx0)] = 0;
            }
            for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                int k = y * bw + x;
                if (x > 0) d[k] = Math.min(d[k], d[k - 1] + 3);
                if (y > 0) {
                    d[k] = Math.min(d[k], d[k - bw] + 3);
                    if (x > 0) d[k] = Math.min(d[k], d[k - bw - 1] + 4);
                    if (x < bw - 1) d[k] = Math.min(d[k], d[k - bw + 1] + 4);
                }
            }
            for (int y = bh - 1; y >= 0; y--) for (int x = bw - 1; x >= 0; x--) {
                int k = y * bw + x;
                if (x < bw - 1) d[k] = Math.min(d[k], d[k + 1] + 3);
                if (y < bh - 1) {
                    d[k] = Math.min(d[k], d[k + bw] + 3);
                    if (x < bw - 1) d[k] = Math.min(d[k], d[k + bw + 1] + 4);
                    if (x > 0) d[k] = Math.min(d[k], d[k + bw - 1] + 4);
                }
            }
            float[] buf = new float[bw * bh];
            for (int attempt = 0; attempt < 2; attempt++) {
                int[] excl = attempt == 0 ? exclLab : fallbackLab;
                int m = 0;
                for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                    int dd = d[y * bw + x];
                    int k = (y + by0) * w + (x + bx0);
                    if (dd > g3 && dd <= o3 && excl[k] == 0) { buf[m] = v[k]; m++; }
                }
                if (m >= 5) {
                    java.util.Arrays.sort(buf, 0, m);
                    out[0][i] = buf[(int) Math.floor(0.5d * (m - 1))];
                    out[1][i] = attempt;
                    break;
                }
            }
        }
        return out;
    }

    // Fraction of each label's pixels with value >= cutoff[i]
    static double[] coverage(float[] v, int[] start, int[] pix, int n, double[] cutoff) {
        double[] f = new double[n];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a || Double.isNaN(cutoff[i])) { f[i] = Double.NaN; continue; }
            int c = 0;
            for (int j = a; j < b; j++) if (v[pix[j]] >= cutoff[i]) c++;
            f[i] = c / (double) (b - a);
        }
        return f;
    }

    // Fraction of each label's pixels that fall inside a mask (e.g. manual artifact areas)
    static double[] maskFraction(boolean[] mask, int[] start, int[] pix, int n) {
        double[] f = new double[n];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) { f[i] = 0; continue; }
            int c = 0;
            for (int j = a; j < b; j++) if (mask[pix[j]]) c++;
            f[i] = c / (double) (b - a);
        }
        return f;
    }

    // Local background per cell and channel from a ring of width ringPx around the cell.
    // Ring pixels exclude the cell itself and every nucleus (neighbouring nuclei would
    // otherwise bias the background). Falls back to excluding only the cell itself when
    // fewer than minRing pixels remain (very dense tissue).
    // Returns out[c] = percentile pct[c] of channel c (its background), out[nCh + c] = ring median,
    // out[2*nCh] = number of ring pixels used.
    static double[][] ringStats(float[][] ch, int w, int h, int[] nucLab, int[] cellLab,
                                int[][] bb, int n, int ringPx, double[] pct, int minRing) {
        int nCh = ch.length;
        double[][] out = new double[2 * nCh + 1][n];
        int maxArea = 1;
        for (int i = 0; i < n; i++) {
            if (bb[1][i] < 0) continue;
            int bw = bb[1][i] - bb[0][i] + 1 + 2 * ringPx;
            int bh = bb[3][i] - bb[2][i] + 1 + 2 * ringPx;
            if (bw * bh > maxArea) maxArea = bw * bh;
        }
        int[] idx = new int[maxArea];
        float[] buf = new float[maxArea];
        for (int i = 0; i < n; i++) {
            if (bb[1][i] < 0) {
                for (int c = 0; c < 2 * nCh + 1; c++) out[c][i] = Double.NaN;
                continue;
            }
            int x0 = Math.max(0, bb[0][i] - ringPx);
            int x1 = Math.min(w - 1, bb[1][i] + ringPx);
            int y0 = Math.max(0, bb[2][i] - ringPx);
            int y1 = Math.min(h - 1, bb[3][i] + ringPx);
            int m = 0;
            for (int pass = 0; pass < 2; pass++) {
                if (pass == 1 && m >= minRing) break;
                m = 0;
                for (int y = y0; y <= y1; y++) {
                    int row = y * w;
                    for (int x = x0; x <= x1; x++) {
                        int k = row + x;
                        if (cellLab[k] == i + 1) continue;
                        if (pass == 0 && nucLab[k] != 0) continue;
                        idx[m] = k;
                        m++;
                    }
                }
            }
            out[2 * nCh][i] = m;
            for (int c = 0; c < nCh; c++) {
                if (m == 0) { out[c][i] = Double.NaN; out[nCh + c][i] = Double.NaN; continue; }
                float[] a = ch[c];
                for (int j = 0; j < m; j++) buf[j] = a[idx[j]];
                java.util.Arrays.sort(buf, 0, m);
                int pi = (int) Math.min(m - 1, Math.floor(pct[c] * m));
                int mi = (int) Math.min(m - 1, Math.floor(0.5d * m));
                out[c][i] = buf[pi];
                out[nCh + c][i] = buf[mi];
            }
        }
        return out;
    }

    // Shape of the signal around each nucleus, inside a disk of radius rPx.
    // Weight of a pixel = max(0, value - cutoff[i]), so only above-cutoff signal counts.
    // Pixels belonging to OTHER cells flagged in 'hide' (e.g. other mCherry candidates)
    // are ignored, so a neighbouring positive soma does not distort this cell's shape,
    // while fibres crossing unlabelled tissue or negative cells stay visible.
    // Returns out[0] = distance (px) of the weighted signal centroid from (cx, cy),
    //         out[1] = elongation sqrt(lambda1/lambda2) of the weighted second moments
    //                  (1 = round blob, large = line-like, e.g. a fibre), capped at 99,
    //         out[2], out[3] = x, y of the weighted signal centroid (analysis pixels).
    // NaN when there is no above-cutoff signal or compute[i] is false.
    static double[][] shape(float[] v, int w, int h, int[] cellLab, boolean[] hide,
                            double[] cx, double[] cy, double[] cutoff, double rPx, boolean[] compute) {
        int n = cx.length;
        double[][] out = new double[4][n];
        double r2 = rPx * rPx;
        for (int i = 0; i < n; i++) {
            out[0][i] = Double.NaN;
            out[1][i] = Double.NaN;
            out[2][i] = Double.NaN;
            out[3][i] = Double.NaN;
            if (!compute[i] || Double.isNaN(cutoff[i])) continue;
            int x0 = Math.max(0, (int) Math.floor(cx[i] - rPx));
            int x1 = Math.min(w - 1, (int) Math.ceil(cx[i] + rPx));
            int y0 = Math.max(0, (int) Math.floor(cy[i] - rPx));
            int y1 = Math.min(h - 1, (int) Math.ceil(cy[i] + rPx));
            double sw = 0;
            double sx = 0;
            double sy = 0;
            double sxx = 0;
            double syy = 0;
            double sxy = 0;
            for (int y = y0; y <= y1; y++) {
                double dy = y + 0.5d - cy[i];
                int row = y * w;
                for (int x = x0; x <= x1; x++) {
                    double dx = x + 0.5d - cx[i];
                    if (dx * dx + dy * dy > r2) continue;
                    int k = row + x;
                    int l = cellLab[k];
                    if (l > 0 && l != i + 1 && hide[l - 1]) continue;
                    double wt = v[k] - cutoff[i];
                    if (wt <= 0) continue;
                    sw += wt; sx += wt * dx; sy += wt * dy;
                    sxx += wt * dx * dx; syy += wt * dy * dy; sxy += wt * dx * dy;
                }
            }
            if (sw <= 0) continue;
            double mx = sx / sw;
            double my = sy / sw;
            double cxx = sxx / sw - mx * mx;
            double cyy = syy / sw - my * my;
            double cxy = sxy / sw - mx * my;
            double tr = 0.5d * (cxx + cyy);
            double d = Math.sqrt(Math.max(0, 0.25d * (cxx - cyy) * (cxx - cyy) + cxy * cxy));
            double l1 = tr + d;
            double l2 = tr - d;
            out[0][i] = Math.sqrt(mx * mx + my * my);
            out[2][i] = cx[i] + mx;
            out[3][i] = cy[i] + my;
            out[1][i] = l2 <= 1e-9d ? 99.0d : Math.min(99.0d, Math.sqrt(l1 / l2));
        }
        return out;
    }
}
