import java.nio.file.Files
import qupath.lib.analysis.features.ObjectMeasurements
import qupath.lib.images.ImageData
import qupath.lib.io.PathIO
import qupath.lib.objects.PathObjects
import qupath.lib.objects.classes.PathClass
import qupath.lib.objects.hierarchy.PathObjectHierarchy
import qupath.lib.roi.GeometryTools

class ICHNOSGenericPreparation {
 static Map prepare(project, entry, data, core, preparation, boolean preflightOnly, Collection requested = null) {
  def config = core.settings(project)
  def targets = preparation.plan(data, core, requested)
  def detector = config.detector
  boolean reuseCells = detector.method == 'existing'
  if (reuseCells && targets.any { core.freshNucleiNeeded(it) && core.detectionRevision(it) > 0 }) {
   throw new IllegalStateException('The counterstain or analysed tissue changed. Select StarDist and its model in Project setup, then prepare fresh nuclei. Your saved cutoffs are retained.')
  }
  if (targets.isEmpty()) return [regions:[], message:'All configured regions already have measurements.']
  if (preflightOnly) return [regions:targets, preflightOnly:true, preservesExistingReviewedRegions:true]

  def base = project.getPath().getParent()
  def model = base.resolve(detector.model ?: '').normalize()
  if (detector.method == 'stardist' && !Files.isRegularFile(model)) {
   throw new IllegalStateException('Choose an existing StarDist model in Project setup before detection.')
  }
  def run = core.statePath(project, 'detection_runs/' + core.stamp() + '_entry_' + entry.getID())
  Files.createDirectories(run)
  boolean changed = data.isChanged()
  try {
   PathIO.writeImageData(run.resolve('before_live.qpdata'), data)
  } finally {
   data.setChanged(changed)
  }

  def signal = new GroovyShell(core.getClassLoader()).evaluate(base.resolve('scripts/ichnos/SignalMeasurements.groovy').toFile())
  def before = preparation.fingerprint(data)
  def settings = [
   dapiDetector:detector.method,
   stardistModel:model.toString(),
   stardistThreshold:detector.threshold,
   stardistPixelSizeUm:detector.pixelSize,
   stardistCellExpansionUm:detector.cellExpansion,
   stardistNormalization:'annotation',
   stardistNormLow:1d,
   stardistNormHigh:99.5d,
   stardistGamma:1d,
   artifactAutoMode:'flag'
  ]
  def nuclearChannel = core.channel('DAPI')
  def markerChannels = core.markerTargets().collect { core.channel(it) }
  def firstMarker = markerChannels ? markerChannels[0] : nuclearChannel
  def channels = [
   nuclear:nuclearChannel,
   marker1:firstMarker,
   marker2:markerChannels.size() >= 2 ? markerChannels[1] : firstMarker
  ]
  def measurementChannels = [DAPI:channels.nuclear, cFos:channels.marker1, mCherry:channels.marker2]
  def originalRows = core.rows(data)
  def items = []
  targets.eachWithIndex { key, index ->
   def mask = core.masks(data).find { it.key == key }
   def hierarchy = new PathObjectHierarchy()
   def plane = mask.annotation.getROI().getImagePlane()
   def roi = GeometryTools.geometryToROI(mask.geometry, plane)
   def annotation = PathObjects.createAnnotationObject(roi, PathClass.fromString('ICHNOS region'))
   annotation.setID(mask.annotation.getID())
   annotation.setName('Analysis region')
   hierarchy.addObject(annotation)

   def artifacts = data.getHierarchy().getAnnotationObjects().findAll { candidate ->
    String label = ((candidate.getName() ?: '') + ' ' + (candidate.getPathClass() ?: '')).toLowerCase(Locale.ROOT)
    candidate.getROI()?.isArea() && candidate.getROI().getImagePlane() == plane &&
     (label.contains('artifact') || label.contains('exclude'))
   }
   def artifactCopies = artifacts.collect { artifact ->
    def copy = PathObjects.createAnnotationObject(artifact.getROI(), artifact.getPathClass())
    copy.setName(artifact.getName())
    copy
   }
   hierarchy.addObjects(artifactCopies)

   if (reuseCells) {
    def candidates = originalRows.findAll { it.regionKey == key }
    if (candidates.isEmpty()) {
     throw new IllegalStateException('No existing cell objects with nucleus ROIs in ' + key + '. Choose StarDist or create cell detections first.')
    }
    for (def row in candidates) {
     def cell = row.cell
     def copy = PathObjects.createCellObject(cell.getROI(), cell.getNucleusROI(), cell.getPathClass(), null)
     copy.setID(cell.getID())
     copy.getMetadata().putAll(cell.getMetadata())
     copy.getMeasurements().putAll(cell.getMeasurements())
     annotation.addChildObject(copy)
    }
   }

   def work = new ImageData(data.getServer(), hierarchy, data.getImageType())
   preparation.measureIsolated(project, work, core, [
    entry:entry, annotation:annotation, mode:'measure', channels:channels, settings:settings,
    settingsSource:'ICHNOS project settings', artifactMode:'flag'
   ])
   def cells = hierarchy.getCellObjects()
   if (cells.isEmpty()) throw new IllegalStateException('No nuclei found in ' + key + '; no source detections changed.')

   def server = data.getServer()
   for (def cell in cells) {
    ObjectMeasurements.addShapeMeasurements(cell, server.getPixelCalibration(), ObjectMeasurements.ShapeFeatures.values())
    ObjectMeasurements.addIntensityMeasurements(
     server, cell, 1d, ObjectMeasurements.Measurements.values().toList(),
     ObjectMeasurements.Compartments.values().toList()
    )
   }
   annotation.setPathClass(mask.annotation.getPathClass())
   annotation.setName(mask.annotation.getName())

   def refreshFields = signal.required(core)
   def markerFields = core.markerTargets().collectMany { target ->
    def name = core.channel(target)
    ['local background', 'median - background', 'soma median'].collect { 'Custom: ' + name + ' ' + it }
   }
   for (def cell in cells) {
    def measurements = cell.getMeasurements()
    def renamed = [:]
    new LinkedHashMap(measurements).each { keyName, value ->
     def actual = keyName.toString().replaceAll(/^Custom: (DAPI|cFos|mCherry) /) { match, role ->
      'Custom: ' + measurementChannels[role] + ' '
     }
     if (actual != keyName) {
      renamed[actual] = value
      measurements.remove(keyName)
     }
    }
    measurements.putAll(renamed)
    cell.setPathClass(PathClass.fromString('DAPI_QC_review'))
    cell.getMetadata().putAll([
     'DAPI.qc.automatic_state':'review',
     'P2.dapi.base_state':'review',
     'P2.dapi.manual_override':'false',
     'P2.last_assigned_class':'DAPI_QC_review',
     'ICHNOS.detectionRevision':core.detectionRevision(key).toString()
    ])
    refreshFields.each { measurements.remove(it) }
    markerFields.each { measurements.remove(it) }
   }

   signal.addToCells(project, server, cells, annotation.getROI(), core)
   annotation.getMetadata().put('P2.DAPI.prepared', 'Yes')
   PathIO.writeImageData(run.resolve('region_' + index + '_prepared.qpdata'), work)
   items.add([key:key, cells:new ArrayList(cells)])
  }

  if (preparation.fingerprint(data) != before) {
   throw new IllegalStateException('The live image changed during preparation; isolated copies retained, nothing merged.')
  }
  core.json(run.resolve('preparation.json'), [
   entryID:entry.getID(), image:entry.getImageName(), regions:targets, channels:config.channels,
   detector:config.detector, status:'ISOLATED_PREPARED_NOT_MERGED', trainedQualityClassifierApplied:false
  ])
  [regions:targets, items:items, before:before, run:run.toString(), entryID:entry.getID()]
 }
}

return ICHNOSGenericPreparation

