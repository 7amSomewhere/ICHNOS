
/* Add missing DAPI regions using an isolated hierarchy; never redetect reviewed regions. */
import java.nio.file.*
import java.security.MessageDigest
import java.awt.image.BufferedImage
import qupath.lib.images.ImageData
import qupath.lib.io.PathIO
import qupath.lib.objects.PathObjects
import qupath.lib.objects.hierarchy.PathObjectHierarchy
import qupath.lib.roi.GeometryTools
import qupath.lib.scripting.QP
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.customizers.ImportCustomizer

class ICHNOSDapiPreparation {
 static String fingerprint(data){
  def cells=data.getHierarchy().getCellObjects().sort{it.getID().toString()}.collect{c->[id:c.getID().toString(),roi:c.getROI()?.getGeometry()?.toText(),nucleus:c.getNucleusROI()?.getGeometry()?.toText(),cls:c.getPathClass()?.toString(),measurements:new TreeMap(c.getMeasurements()),metadata:new TreeMap(c.getMetadata())]}
  def anns=data.getHierarchy().getAnnotationObjects().sort{it.getID().toString()}.collect{a->[id:a.getID().toString(),roi:a.getROI()?.toString(),geometry:a.getROI()?.getGeometry()?.toText(),cls:a.getPathClass()?.toString(),name:a.getName(),metadata:new TreeMap(a.getMetadata())]}
  def text=qupath.lib.io.GsonTools.getInstance().toJson([cells:cells,annotations:anns])
  MessageDigest.getInstance('SHA-256').digest(text.getBytes('UTF-8')).encodeHex().toString()
 }
 static List plan(data,core,Collection requested=null){
  def rows=core.rows(data),status=core.preparation(data,rows)
  if(requested!=null&&(requested.isEmpty()||requested.any{!status.containsKey(it)}))throw new IllegalArgumentException('Choose existing regions to prepare.')
  def targets=status.findAll{k,v->(requested==null||k in requested)&&v.status!='READY'}.keySet().toList()
  targets.each{k->
   def old=rows.findAll{it.regionKey==k}
   if(status[k].status!='NEEDS_DAPI_REFRESH'&&old.any{core.preparedCell(it.cell)||core.manualDAPI(it.cell)||it.cell.getMetadata().keySet().any{key->key.startsWith('P2.truth.')}})throw new IllegalStateException(k+' contains reviewed or labelled cells but needs measurement repair. Preserve these cells; do not redetect them.')
  }
  targets
 }
 static Map prepare(project,entry,data,core,boolean preflightOnly=true,Collection requested=null){
  def cfg=core.settings(project)
  if(cfg.compatibility.legacyPreparation!=true||(cfg.detectionEpoch?:0)>0){
   def generic=new GroovyShell(core.getClassLoader()).evaluate(project.getPath().getParent().resolve('scripts/ichnos/GenericPreparation.groovy').toFile())
   return generic.prepare(project,entry,data,core,this,preflightOnly,requested)
  }
  def targets=plan(data,core,requested),base=project.getPath().getParent()
  if(targets.isEmpty())return [regions:[],message:'All outlined regions already have DAPI preparation.']
  if (preflightOnly) return [regions:targets, preflightOnly:true, preservesExistingReviewedRegions:true]

  def before = fingerprint(data)
  def run = core.statePath(project, 'dapi_development/' + core.stamp() + '_entry_' + entry.getID())
  Files.createDirectories(run)
  boolean changed = data.isChanged()
  try {
   PathIO.writeImageData(run.resolve('before_live.qpdata'), data)
  } finally {
   data.setChanged(changed)
  }

  def signal = new GroovyShell(core.getClassLoader()).evaluate(base.resolve('scripts/ichnos/SignalMeasurements.groovy').toFile())
  boolean savedQuality = cfg.dapiClassifier?.configured != true || cfg.dapiClassifier.mode == 'saved'
  // Preserve the detector settings used by the earlier preparation format when reprocessing its images.
  boolean savedDetectorPreset = entry.getImageName() ==~ /^#18-S[0-9]+(?:-|\b).*/
  Map settings = savedDetectorPreset ?
   [stardistPixelSizeUm:0.25d, stardistThreshold:0.35d, dapiMinContrast:1.75d, dapiMinEdgeDrop:0.60d] : [:]
  def items=[]
  targets.each{key->
   def mask=core.masks(data).find{it.key==key},hierarchy=new PathObjectHierarchy()
   def annotation=PathObjects.createAnnotationObject(GeometryTools.geometryToROI(mask.geometry,mask.annotation.getROI().getImagePlane()),mask.annotation.getPathClass())
   annotation.setID(mask.annotation.getID());annotation.setName(key)
   hierarchy.addObject(annotation)
   def artifacts=data.getHierarchy().getAnnotationObjects().findAll{a->String s=((a.getName()?:'')+' '+(a.getPathClass()?:'')).toLowerCase(Locale.ROOT);a.getROI()?.isArea()&&a.getROI().getImagePlane()==annotation.getROI().getImagePlane()&&(s.contains('artifact')||s.contains('exclude'))}.collect{a->def copy=PathObjects.createAnnotationObject(a.getROI(),a.getPathClass());copy.setName(a.getName());copy}
   hierarchy.addObjects(artifacts)
   def work=new ImageData(data.getServer(),hierarchy,data.getImageType())
   measureIsolated(project, work, core, [
    entry:entry, annotation:annotation, mode:savedQuality ? 'dapi_qc' : 'measure',
    channels:[nuclear:'DAPI', marker1:'cFos', marker2:'mCherry'],
    settings:settings, settingsSource:savedDetectorPreset ? 'saved detector preset' : 'default',
    artifactMode:savedQuality ? null : 'flag', qcOutput:run.resolve(key)
   ])
   if(!savedQuality)work.hierarchy.cellObjects.each{cell->
    qupath.lib.analysis.features.ObjectMeasurements.addShapeMeasurements(cell,work.server.pixelCalibration,qupath.lib.analysis.features.ObjectMeasurements.ShapeFeatures.values())
    qupath.lib.analysis.features.ObjectMeasurements.addIntensityMeasurements(work.server,cell,1d,qupath.lib.analysis.features.ObjectMeasurements.Measurements.values().toList(),qupath.lib.analysis.features.ObjectMeasurements.Compartments.values().toList())
    cell.setPathClass(qupath.lib.objects.classes.PathClass.fromString('DAPI_QC_review'))
    cell.getMetadata().put('DAPI.qc.automatic_state','review');cell.getMetadata().put('P2.dapi.base_state','review')
    cell.getMetadata().put('P2.dapi.manual_override','false');cell.getMetadata().put('P2.last_assigned_class','DAPI_QC_review')
   }
   def fresh=core.rows(work).findAll{it.regionKey==key}
   if(fresh.isEmpty())throw new IllegalStateException('No nuclei were found for '+key+'. Isolated outputs retained; source unchanged.')
   if(fresh.any{!core.preparedCell(it.cell)})throw new IllegalStateException('DAPI QC did not finish for '+key+'. Source unchanged.')
   signal.addToCells(project,work.getServer(),fresh*.cell,annotation.getROI(),core)
   annotation.getMetadata().put('P2.DAPI.prepared','Yes')
   PathIO.writeImageData(run.resolve(key+'_prepared.qpdata'),work)
   items<<[key:key,cells:fresh*.cell]
  }
  if(fingerprint(data)!=before)throw new IllegalStateException('The source image changed while detection ran. Isolated outputs retained; nothing merged.')
  def result=[regions:targets,items:items,before:before,run:run.toString(),entryID:entry.getID()]
  core.json(run.resolve('preparation.json'),[entryID:entry.getID(),image:entry.getImageName(),regions:targets,candidates:items.collectEntries{[(it.key):it.cells.size()]},sourceFingerprint:before,sourcePreserved:true,PV:'anatomy only',status:'ISOLATED_PREPARED_NOT_MERGED'])
  result
 }
 static void measureIsolated(project, ImageData image, core, Map preparation) {
  def script = project.getPath().getParent().resolve('scripts/ichnos/NucleusDetection.groovy')
  def imports = new ImportCustomizer()
  imports.addStaticStars('qupath.lib.gui.scripting.QPEx')
  def config = new CompilerConfiguration()
  config.addCompilationCustomizers(imports)
  def bindings = new Binding([preparation:preparation, out:new PrintWriter(System.out, true)])
  QP.setBatchProjectAndImage(project, image)
  try {
   new GroovyShell(core.getClassLoader(), bindings, config).evaluate(script.toFile())
  } finally {
   QP.resetBatchProjectAndImage()
  }
 }

 static void merge(project,entry,data,core,Map result){
  if(result.regions.isEmpty())return
  if(entry.getID()!=result.entryID||fingerprint(data)!=result.before)throw new IllegalStateException('The source changed. Prepared copies are retained; nothing merged.')
  def existing=core.rows(data),hierarchy=data.getHierarchy()
  def old=existing.findAll{it.regionKey in result.regions}*.cell
  def annMap=core.regions(data).collectEntries{[(core.regionKey(it)):it]}
  hierarchy.removeObjects(old,true)
  result.items.each{item->
   item.cells.each{it.getParent()?.removeChildObject(it)}
   annMap[item.key].addChildObjects(item.cells)
   annMap[item.key].getMetadata().put('P2.DAPI.prepared','Yes')
   annMap[item.key].getMetadata().put('P2.DAPI.preparation_run',result.run)
   annMap[item.key].metadata.put('ICHNOS.detectionRevision',core.detectionRevision(item.key).toString())
  }
  hierarchy.fireHierarchyChangedEvent(this)
  data.setChanged(true);core.backupSave(project,entry,data)
  entry.putMetadataValue('P2.DAPI.PreparedRegions',core.preparation(data,core.rows(data)).findAll{k,v->v.status=='READY'}.keySet().join(';'))
  project.syncChanges()
  core.json(Paths.get(result.run).resolve('merged.json'),[entryID:entry.getID(),regions:result.regions,removedLegacyCandidates:old.size(),addedCandidates:result.items.sum{it.cells.size()},preservedRegions:annMap.keySet().findAll{!(it in result.regions)},status:'MERGED_DEVELOPMENT_QC_REQUIRES_REVIEW'])
 }
}
return ICHNOSDapiPreparation
