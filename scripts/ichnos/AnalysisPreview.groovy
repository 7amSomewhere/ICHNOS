

/* ICHNOS preview and analysis controls. */

import java.nio.file.*

import java.util.concurrent.Executors

import java.util.concurrent.FutureTask

import java.util.concurrent.Callable

import javafx.application.Platform

import javafx.beans.value.ChangeListener

import javafx.geometry.Insets

import javafx.scene.Scene

import javafx.scene.control.*

import javafx.scene.layout.*

import javafx.stage.Stage

import qupath.lib.gui.QuPathGUI

import qupath.lib.gui.viewer.OverlayOptions

import qupath.lib.gui.viewer.PathObjectPainter

import qupath.lib.regions.ImageRegion

import java.awt.Graphics2D

import java.awt.RenderingHints

import qupath.lib.gui.viewer.overlays.PathOverlay

import qupath.lib.images.ImageData

import qupath.lib.objects.PathObjects

import qupath.lib.objects.classes.PathClass

import qupath.lib.objects.hierarchy.PathObjectHierarchy





/* Draw the current preview objects at every zoom; do not reuse coloured overlay tiles. */

class ICHNOSPreviewPainter {
 static List classificationTags(Map row,String markerA,String markerB){
  String base='DAPI_QC_count'
  if(row.dapi!='count')return [PathClass.fromString(row.dapi=='ignore'?'DAPI_QC_ignore':row.dapi=='artifact'?'artifact_excluded':'DAPI_QC_review')]
  String a=base+': '+markerA,b=base+': '+markerB
  String combined=base+(row.cFos==true?': '+markerA:'')+(row.mCherry==true?': '+markerB:'')
  def tags=[PathClass.fromString(combined)]
  if(row.cFos==true)tags<<PathClass.fromString(a)
  if(row.mCherry==true)tags<<PathClass.fromString(b)
  tags.unique()
 }
 static boolean isClassVisible(List tags,OverlayOptions options){
  if(tags==null||tags.isEmpty())return true
  tags.any{!options.isPathClassHidden(it)}
 }


 static void paint(Graphics2D g,ImageRegion region,double downsample,PathObjectHierarchy hierarchy,OverlayOptions options,Set visibleIds=null,Closure visibility=null){

  if(g==null||region==null||hierarchy==null)return

  def graphics=(Graphics2D)g.create()

  try{

   graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_OFF)

   def visible=hierarchy.getAllDetectionsForRegion(region)

   if(visibleIds!=null)visible=visible.findAll{it.getID().toString() in visibleIds}

   if(visibility!=null)visible=visible.findAll{visibility.call(it.getID().toString())}

   PathObjectPainter.paintSpecifiedObjects(graphics,visible,options,hierarchy.getSelectionModel(),downsample)

  }finally{graphics.dispose()}

 }

}



def app=QuPathGUI.getInstance()

def fxCall={Closure c->if(Platform.isFxApplicationThread())return c();def t=new FutureTask({c()} as Callable);Platform.runLater(t);t.get()}

def project=fxCall{app.getProject()}

if(project==null)throw new IllegalStateException('Open a QuPath project first.')

def base=project.getPath().getParent()

def engine=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/AnalysisCore.groovy').toFile())

def projectConfig=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/ProjectConfig.groovy').toFile())

if(projectConfig.find(project)==null){

 fxCall{

  def setup=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/ProjectSetup.groovy').toFile())

  setup.open(app,project,app.getViewer().getImageData(),projectConfig,{cfg->new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/AnalysisPreview.groovy').toFile())})

 }

 return

}

def firstConfig=engine.settings(project)
def setupForLaunch=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/ProjectSetup.groovy').toFile())
boolean reviewSetup=fxCall{firstConfig.projectSetupComplete!=true||setupForLaunch.needsSessionReview(app,project)}
if(reviewSetup){
 fxCall{
  def running=app.getStage().getProperties().get('P2_IMAGE_PREVIEW')
  if(running?.busy){running.status.setText('Wait for processing to finish before changing project setup.');running.openWindows?.call()}
  else setupForLaunch.open(app,project,app.getViewer().getImageData(),projectConfig,{cfg->new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/AnalysisPreview.groovy').toFile())},true)
 }
 return null
}
if(firstConfig.dapiClassifier?.configured!=true){
 def options=engine.classifierOptions(project)
 fxCall{def running=app.getStage().getProperties().get('P2_IMAGE_PREVIEW');if(running?.busy){running.status.setText('Wait for processing to finish before changing classifiers.');running.openWindows?.call()}else options.openChoice(app,project,engine,firstConfig,{new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/AnalysisPreview.groovy').toFile())})}
 return null
}

def imageActions=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/CurrentImageActions.groovy').toFile())

def preparer=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/DapiPreparation.groovy').toFile())
def signals=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/SignalMeasurements.groovy').toFile())

fxCall{

 def configurationSignature=qupath.lib.io.GsonTools.getInstance().toJson(projectConfig.canonical([setup:projectConfig.structuralSignature(firstConfig),detector:firstConfig.detector,dapiClassifier:firstConfig.dapiClassifier,models:firstConfig.models.collectEntries{k,v->[(k):v.sha256]}]))
 def previous=app.getStage().getProperties().get('P2_IMAGE_PREVIEW')

 def resume=[:]

 if(previous!=null){

  if(!previous.closed&&previous.rendererVersion==51&&previous.configurationSignature==configurationSignature&&previous.project?.getPath()?.toString()==project.getPath().toString()){previous.openWindows.call();previous.intro?.replay?.call();return}

  if(previous.busy){previous.status.setText('Wait for processing to finish.');if(previous.openWindows!=null)previous.openWindows.call();else{previous.stage.show();previous.stage.toFront()};return}

  if(previous.frame!=null)resume=[data:previous.frame.data,profile:engine.readCopy(previous.frame.profile),region:previous.regionChoice?.getValue(),metric:previous.metric?.getValue(),target:previous.target?.getValue()]

  resume.views=previous.windows?.collectEntries{k,w->[(k):[region:w.region?.getValue(),metric:w.metric?.getValue(),destinations:w.destinations?.collectEntries{key,c->[(key):c.isSelected()]}]]}

  resume.activeTab=previous.tabs?.getSelectionModel()?.getSelectedItem()?.getUserData()?:previous.activeWindow

  previous.skipSaveOnClose=true;if(previous.dispose!=null){previous.dispose.call();previous.windows?.values()?.each{it.stage.hide()}}else previous.stage.close()

 }

 def viewer=app.getViewer(),stage=new Stage(),executor=Executors.newSingleThreadExecutor()

 def state=[closed:false,busy:false,frame:null,overlay:null,restoreDetection:viewer.getOverlayOptions().getShowDetections(),stage:stage,rendererVersion:51,configurationSignature:configurationSignature]

 // The native Class list is the single source of display visibility.
 def classVisibilityOptions=viewer.getOverlayOptions()
 def visibilityListener={ignored->if(!state.closed)viewer.repaint()} as javafx.beans.InvalidationListener
 def visibilityProperties=[classVisibilityOptions.selectedClassesProperty(),classVisibilityOptions.selectedClassVisibilityModeProperty(),classVisibilityOptions.useExactSelectedClassesProperty()]
 visibilityProperties.each{it.addListener(visibilityListener)}
 def markerNames=engine.markerTargets().collect{engine.channel(it)}
 def markerClasses=markerNames.collect{PathClass.fromString('DAPI_QC_count: '+it)}+(markerNames.size()>=2 ? [PathClass.fromString('DAPI_QC_count: '+markerNames.take(2).join(': '))] : [])
 def missingClasses=markerClasses.findAll{!app.getAvailablePathClasses().contains(it)}
 if(!missingClasses.isEmpty()){
  app.getAvailablePathClasses().addAll(missingClasses)
  project.setPathClasses(new ArrayList(app.getAvailablePathClasses()));project.syncChanges()
 }
 def markerVisibility=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/MarkerVisibility.groovy').toFile())
 markerVisibility.install(app,engine)
 def operationClass=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/OperationProgress.groovy').toFile())
 state.operation=operationClass.create()
 def cfg=engine.settings(project)

 def title=new Label(),health=new Label(),counts=new Label(),status=new Label('Development workflow. No image has been changed.')

 [title,health,counts,status].each{it.setWrapText(true)}

 def regionChoice=new ComboBox<String>(),chooseImage=new Button('Use this image for this animal'),prepareDAPI=new Button('Prepare missing DAPI regions'),updateMeasurements=new Button('Update channel measurements')

 def metric=new ComboBox<String>(),slider=new Slider(0d,1d,0.5d),cutoff=new TextField('0.5'),useFilter=new CheckBox('Include this optional cutoff in scoring')

 def help=new Label(),parameterCounts=new Label();help.setWrapText(true);parameterCounts.setWrapText(true)

 def modes=engine.parameterModes()

 modes.each{it.name=engine.text(it.name)}

 metric.getItems().setAll(modes*.name);metric.getSelectionModel().select(0)

 def target=new ComboBox<String>();target.getItems().addAll(engine.TARGETS);target.setValue(engine.markerTargets()?engine.markerTargets()[0]:'DAPI')

 def dapiSource=new ComboBox<String>();dapiSource.getItems().addAll('saved','trained');dapiSource.setValue('saved')

 def heldout=new CheckBox('Keep this whole animal out of all model training')

 def labelInfo=new Label();labelInfo.setWrapText(true)

 def saveSettings=new Button('Save this image settings'),apply=new Button('Apply this image'),export=new Button('Export all applied counts'),reload=new Button('Reload current image')

 def applyDAPI=new Button('Apply DAPI QC only'),applyCF=new Button('Apply cFos'),applyMC=new Button('Apply mCherry')
 def markerButtons=engine.markerTargets().collectEntries{t->[(t):t=='cFos'?applyCF:t=='mCherry'?applyMC:new Button('Apply '+engine.label(t))]}

 def copyDAPI=new Button('Copy DAPI QC to other regions')

 copyDAPI.setTooltip(new Tooltip('Copy the selected region\'s DAPI QC cutoffs and enabled states to the other regions on this image. Their DAPI settings are replaced; marker settings and cell geometry stay intact. You can then tune each region independently.'))

 applyDAPI.setTooltip(new Tooltip('Save the accepted/ignored/review DAPI classes using enabled DAPI cutoffs. Marker training is not required.'))

 apply.setTooltip(new Tooltip('Apply the full DAPI + cFos + mCherry analysis. Each marker can use a trained classifier or your enabled fluorescence cutoffs.'))

 def show=new Button('Show combined preview'),original=new Button('Close preview / show applied detections')

 def positive=new Button('Label positive / real'),negative=new Button('Label negative / false'),uncertain=new Button('Label uncertain'),remove=new Button('Remove selected labels')

 def showMarker=new Button('Show DAPI + selected marker'),showPV=new Button('Show DAPI + PV guide')

 def saveLabels=new Button('Save labels'),train=new Button('Train selected classifier'),importDapi=new Button('Import my previous DAPI corrections as labels')

 def currentMode={modes[metric.getSelectionModel().getSelectedIndex()]}

 def activeProfile={engine.regionProfile(state.frame.profile,regionChoice.getValue())}

 def activeRows={state.frame.rows.findAll{it.regionKey==regionChoice.getValue()}}

 def clearOverlay={

  if(state.overlay!=null)viewer.getCustomOverlayLayers().remove(state.overlay)

  state.overlay=null

  viewer.getOverlayOptions().setShowDetections(state.restoreDetection as boolean);viewer.repaint()

 }

 def refreshLabels={

  if(state.frame==null)return

  def cells=activeRows.call()*.cell

  labelInfo.setText(engine.TARGETS.collect{t->def c=cells.findAll{((it.metadata.get('P2.truth.'+t+'.revision')?:'0') as int)==(((cfg.channelRevisions?:[:])[t]?:0) as int)}.collect{it.getMetadata().get('P2.truth.'+t)}.findAll{it!=null}.countBy{it};engine.label(t)+': '+c}.join('\n')+'\nLabels do not change counts or retrain a model until Train is clicked.')

 }

 def paintPreview={

  if(state.frame==null)return

  def f=state.frame,mode=currentMode()

  engine.score(f.rows,f.profile,f.models)

  def summaries=engine.summaries(f.data,f.entry,f.rows,engine.markerReadiness(f.data,f.profile,f.models))

  counts.setText('COMBINED RESULT — all enabled cutoffs:\n'+summaries.collect{r->r.BrainRegion+' '+r.Side+': '+(r.DAPI==null?r.Status:engine.channel('DAPI')+' '+r.DAPI+' | ignore '+r.DAPI_ignore+' | review '+r.DAPI_review+' | '+engine.markerTargets().collect{t->engine.channel(t)+' '+(r[t]==null?'unscored':r[t])}.join(' | ')+' | double '+(r.Double==null?'unscored':r.Double))}.join('\n')+'\nCombined results use all enabled cutoffs in each region. Apply DAPI QC only commits them. Unconfigured regions stay pending.')

  state.visiblePreviewIds=state.previewAllRegions==true||(mode.kind=='combined'&&mode.target==null)?null:(activeRows.call()*.id as Set)

  f.visibilityTags=[:]
  state.previewClassVisible={String id->ICHNOSPreviewPainter.isClassVisible(f.visibilityTags[id],viewer.getOverlayOptions())}
  f.rows.each{r->
   f.visibilityTags[r.id]=ICHNOSPreviewPainter.classificationTags(r,engine.channel('cFos'),engine.channel('mCherry'))
   if(r.dapi=='count'){def positives=engine.markerTargets().findAll{r[it]==true};f.visibilityTags[r.id]=positives?positives.collect{PathClass.fromString('DAPI_QC_count: '+engine.channel(it))}+[PathClass.fromString('DAPI_QC_count: '+positives.collect{engine.channel(it)}.join(': '))]:[PathClass.fromString('DAPI_QC_count')]}


   def p=engine.regionProfile(f.profile,r.regionKey)

   String name=r.combined

   if(mode.kind=='combined'&&mode.target=='DAPI')name=r.dapi

   if(mode.kind=='combined'&&mode.target in engine.markerTargets())name=r.dapi!='count'?r.dapi:r[mode.target]==null?'unscored':r[mode.target]?(mode.target=='cFos'?'cFos_only':'mCherry_only'):'negative'

   int color=[count:0x33aaff,ignore:0x9c2626,artifact:0x777777,review:0xffd400,unscored:0x33aaff,cFos_only:0xff00ff,mCherry_only:0x00ff00,double_positive:0xffff00,negative:0x3377ff,unconfigured:0x888888][name]?:0x777777
   if(mode.kind=='combined'&&mode.target in engine.markerTargets()&&r.dapi=='count'&&r[mode.target]==true)color=engine.markerColour(mode.target)
   if(name=='cFos_only'&&engine.primaryPair())color=engine.markerColour(engine.primaryPair()[0])
   if(name=='mCherry_only'&&engine.primaryPair().size()>=2)color=engine.markerColour(engine.primaryPair()[1])
   if(name=='double_positive')color=markerVisibility.sharedColour(viewer.getOverlayOptions(),engine.channel(engine.primaryPair()[0]),engine.channel(engine.primaryPair()[1]))

   if(mode.kind!='combined'&&(state.previewAllRegions==true||r.regionKey==regionChoice.getValue())){

    def raw=r.values[mode.key]

    if(!engine.validMeasurement(raw)){color=0x888888;name='missing'}

    else if(mode.kind=='vote'){boolean above=(raw as double)>p[mode.target+'Cutoff'];color=above?0x3388ff:0xffa500;name=above?'above_vote':'below_vote'}

    else{

     def result=engine.testRule(r,mode.id,p.filters[mode.id])

     boolean flagged=result.state=='fail'

     color=result.state=='missing'?0x888888:flagged?0xffa500:0x3388ff;name=result.state=='missing'?'missing':flagged?'flagged':'unflagged'

    }

   }

   def previewClass=PathClass.fromString('P2_preview_'+name,color)
   if(previewClass.getColor()!=color)previewClass.setColor(color as Integer)
   f.previewCells[r.id].setPathClass(previewClass)

  }

  if(state.overlay==null){

   def options=new OverlayOptions(viewer.getOverlayOptions());options.setShowAnnotations(false);options.setShowDetections(true);options.setFillDetections(false)

   options.setMeasurementMapper(null)
   // Preview colours use temporary classes; filter by the real analysis classes above.
   options.selectedClassesProperty().clear()
   options.setSelectedClassVisibilityMode(OverlayOptions.ClassVisibilityMode.HIDE_SELECTED)

   state.restoreDetection=viewer.getOverlayOptions().getShowDetections()

   viewer.getOverlayOptions().setShowDetections(false)

   state.overlay=({g,region,ds,data,complete->ICHNOSPreviewPainter.paint(g,region,ds,f.previewData.getHierarchy(),options,state.visiblePreviewIds,state.previewClassVisible)} as PathOverlay)

   viewer.getCustomOverlayLayers().add(state.overlay)

  }

  if(mode.kind=='combined')parameterCounts.setText('Showing the combined result for '+(state.previewAllRegions==true?'all regions':regionChoice.getValue())+'. Manual corrections and artifact masks retain priority.')

  else{

   def rp=activeProfile.call(),checks=activeRows.call().collect{r->

    if(mode.kind=='vote'){def raw=r.values[mode.key];return !engine.validMeasurement(raw)?'missing':(raw as double)>(rp[mode.target+'Cutoff'] as double)?'pass':'fail'}

    engine.testRule(r,mode.id,rp.filters[mode.id]).state

   }.countBy{it}

   parameterCounts.setText(regionChoice.getValue()+': this parameter only — '+(checks.pass?:0)+' pass, '+(checks.fail?:0)+' fail, '+(checks.missing?:0)+' missing. '+(mode.reviewOnly?'Review only.':mode.kind=='vote'||rp.filters[mode.id]?.active==true?'Included in combined scoring.':'Preview only; cutoff is not enabled.'))

  }

  f.previewData.getHierarchy().fireObjectClassificationsChangedEvent(this,new ArrayList(f.previewCells.values()));viewer.repaint()

  if(state.uiRefresh!=null)state.uiRefresh.call()

 }

 def configure

 configure={

  if(state.frame==null)return

  state.configuring=true

  try{

   def f=state.frame,m=currentMode(),p=activeProfile.call()

   dapiSource.setDisable(f.models.DAPI==null);dapiSource.setValue(p.dapiVoteSource)

   copyDAPI.setText('Copy DAPI QC from '+regionChoice.getValue()+' to other regions')

   copyDAPI.setDisable(engine.regions(f.data).size()<2||engine.dapiFilters(p).isEmpty())

   boolean combined=m.kind=='combined'

   slider.setDisable(combined||m.readOnly==true);cutoff.setDisable(combined||m.readOnly==true)

   useFilter.setDisable(combined||m.readOnly==true)

   if(!combined){

    double value

    if(m.kind=='vote')value=p[m.target+'Cutoff'] as double

    else{

     def rule=p.filters[m.id]

     if(rule==null){def v=activeRows.call().collect{it.values[m.key]}.findAll{engine.validMeasurement(it)}.sort();double init=m.reviewOnly?(m.direction=='max'?3d:0d):(m.direction=='max'&&!v.isEmpty()?(v.last() as double):0d);rule=[measurement:m.key,target:(m.ruleTarget?:m.target),direction:m.direction?:'min',cutoff:init,active:false,reviewOnly:m.reviewOnly==true];p.filters[m.id]=rule}

     value=rule.cutoff as double

    }

    def vals=activeRows.call().collect{it.values[m.key]}.findAll{engine.validMeasurement(it)}.sort()

    double min=m.signed?(vals.isEmpty()?-1d:Math.min(-1d,vals.first() as double)):0d

    double max=m.bounded?1d:vals.isEmpty()?100d:Math.max(1d,vals.last() as double)*1.05d

    min=Math.min(min,value);max=Math.max(max,value)

    slider.setMin(min);slider.setMax(max);slider.setValue(value);cutoff.setText(Double.toString(value))

    useFilter.setSelected(m.kind=='vote'?engine.markerMode(p,m.target)=='classifier':p.filters[m.id]?.active==true)

   }else useFilter.setSelected(false)

   help.setText(combined?'Combined DAPI: blue passes all enabled cutoffs; dark red fails at least one; yellow has missing measurements or a manual review; grey is unconfigured or artifact. Marker colours appear after marker training.':m.kind=='vote'?'Green passes this marker cutoff; red fails it. Other enabled filters are applied only in the combined result.':m.reviewOnly?'Orange fails this review check; blue passes it. This check does not change counts.':'Only '+regionChoice.getValue()+' is shown: blue passes this parameter; orange fails it; grey means missing measurement. Tick Include this optional cutoff in scoring to use it in the combined result.')

  }finally{state.configuring=false}

 }

 def load

 load={

  if(state.busy||state.closed)return

  clearOverlay.call()

  try{

   if(app.getProject()!=project)throw new IllegalStateException('This preview belongs to a different QuPath project.')

   def data=viewer.getImageData(),entry=project.getEntry(data)

   if(entry==null)throw new IllegalStateException('Open a project tissue image.')

   cfg=engine.settings(project)

   def rows=engine.rows(data),p=(resume.data!=null&&resume.data.is(data)?engine.normalizeProfile(engine.readCopy(resume.profile)):engine.profile(cfg,entry)),models=engine.loadModels(base,cfg)
   engine.disableUnavailableMarkerClassifiers(p,models,engine.regions(data).collect{engine.regionKey(it)})

   String oldRegion=regionChoice.getValue();state.configuring=true;regionChoice.getItems().setAll(engine.regions(data).collect{engine.regionKey(it)});regionChoice.setValue(oldRegion in regionChoice.getItems()?oldRegion:regionChoice.getItems()[0]);state.configuring=false

   def hierarchy=new PathObjectHierarchy(),clones=[:]

   rows.each{r->def c=PathObjects.createCellObject(r.cell.getROI(),r.cell.getNucleusROI(),null,null);c.setID(r.cell.getID());clones[r.id]=c}

   hierarchy.addObjects(new ArrayList(clones.values()))

   def previewData=new ImageData(data.getServer(),hierarchy,data.getImageType())

   state.frame=[data:data,entry:entry,rows:rows,profile:p,models:models,previewData:previewData,previewCells:clones]

   title.setText(entry.getImageName()+' | sample '+engine.animal(entry))

   int points=data.getHierarchy().getAnnotationObjects().findAll{it.getROI().isPoint()}.sum{it.getROI().getAllPoints().size()}?:0

   health.setText((engine.selected(cfg,entry)?'SELECTED analysis image':'NOT selected as this animal\'s analysis image')+'\nDAPI combined rules: '+(entry.getMetadataValue('P2.DAPI.Applied') in ['Yes','Partial']?'applied to '+(entry.getMetadataValue('P2.DAPI.AppliedRegions')?:'all regions'):'settings need Apply DAPI QC only')+'\nModels: '+engine.TARGETS.collect{t->engine.label(t)+': '+engine.modelState(cfg,t)}.join(' | ')+'\nPoint references: '+points+' (not cell detections). Development only; independent validation incomplete.')

   heldout.setSelected(engine.animal(entry) in cfg.heldOutAnimals)

   apply.setDisable(false);markerButtons.values().each{it.setDisable(false)}

   applyDAPI.setDisable(!engine.preparation(data,rows).any{k,v->v.status=='READY'});updateMeasurements.setDisable(rows.isEmpty())

   configure.call();refreshLabels.call();paintPreview.call()

   status.setText('Loaded existing DAPI objects. No detection or saved classification was changed.')

  }catch(Throwable ex){state.frame=null;status.setText(ex.getMessage());if(state.uiRefresh!=null)state.uiRefresh.call()}

 }



 def currentSettings={
  def p=engine.normalizeProfile(state.frame.profile)

  def mode=currentMode()

  if(mode.kind!='combined'&&mode.readOnly!=true){

   double typed=Double.parseDouble(cutoff.getText())

   if(!Double.isFinite(typed)||(mode.bounded&&(typed<0||typed>1)))throw new IllegalArgumentException('Enter a finite cutoff; vote cutoffs must be between 0 and 1.')

   def rp=engine.regionProfile(p,regionChoice.getValue())

   if(mode.kind=='vote')rp[mode.target+'Cutoff']=typed

   else rp.filters[mode.id].cutoff=typed

  }



  p
 }

 def saveCurrent={boolean allowImageSwitch=false->
  if(state.frame==null||state.busy)throw new IllegalStateException('Load an image and wait for the current operation.')
  def f=state.frame
  if(!allowImageSwitch&&viewer.getImageData()!=f.data)throw new IllegalStateException('Reload the current image first.')
  def fresh=engine.settings(project),p=currentSettings.call()

  def saved=engine.profile(fresh,f.entry)

  boolean changed=fresh.images[f.entry.getID()]==null||engine.profileSignature(p)!=engine.profileSignature(saved)

  p.revision=((fresh.images[f.entry.getID()]?.revision?:0) as int)+(changed?1:0)

  p.image=f.entry.getImageName();p.animal=engine.animal(f.entry)

  def id=engine.animal(f.entry);boolean heldChanged=(id in fresh.heldOutAnimals)!=heldout.isSelected()

  if(changed||heldChanged||fresh.schemaVersion!=4){

   def backup=engine.statePath(project,'backups/settings_'+engine.stamp()+'.json');Files.createDirectories(backup.getParent());Files.copy(engine.statePath(project,'settings.json'),backup)

   fresh.images[f.entry.getID()]=p;fresh.schemaVersion=4

   fresh.heldOutAnimals.remove(id);if(heldout.isSelected())fresh.heldOutAnimals.add(id)

   engine.json(engine.statePath(project,'settings.json'),fresh)

  }

  cfg=fresh

  status.setText('Settings retained for this image. Apply DAPI QC only commits the combined DAPI result.')

  p

 }



 def confirmScoring={String heading,String message,String proceedText->
  def proceed=new ButtonType(proceedText,ButtonBar.ButtonData.OTHER)
  def dialog=new Alert(Alert.AlertType.WARNING,message,ButtonType.CANCEL,proceed)
  dialog.initOwner(stage)
  dialog.setTitle('ICHNOS')
  dialog.setHeaderText(heading)
  dialog.getDialogPane().setPrefWidth(590d)
  def back=dialog.getDialogPane().lookupButton(ButtonType.CANCEL)
  back.setText('Back to preview')
  back.setDefaultButton(true)
  dialog.showAndWait().orElse(ButtonType.CANCEL)==proceed
 }
 def changedChannelLabels={Map regions->
  engine.TARGETS.findAll{t->regions.values().any{t in it}}.collect{engine.label(it)}.join(', ')
 }
 def workingChanges={Map fresh->
  def f=state.frame
  if(f==null)return [:]
  def regions=engine.regions(f.data).collect{engine.regionKey(it)}
  engine.markerApplications(project).changedRegions(engine,currentSettings.call(),engine.profile(fresh,f.entry),fresh,regions)
 }
 state.confirmCloseSettings={
  def f=state.frame
  if(f==null)return true
  def fresh=engine.settings(project),api=engine.markerApplications(project)
  def regions=engine.regions(f.data).collect{engine.regionKey(it)}
  def changes=workingChanges.call(fresh)
  def pending=api.staleRegions(engine,f.entry,engine.profile(fresh,f.entry),fresh,regions)
  if(changes.isEmpty()&&pending.isEmpty())return true
  def affected=(changes.keySet()+pending.keySet()).collectEntries{k->[(k):((changes[k]?:[])+(pending[k]?:[])).unique()]}
  String message='Apply '+changedChannelLabels.call(affected)+' on this image to update the next export. Closing keeps your settings for later.'
  confirmScoring.call(changes.isEmpty()?'Settings still need to be applied':'Your slider changes have not been applied',message,'Save settings and close')
 }

 heldout.setOnAction{try{saveCurrent.call();status.setText('Saved whole-animal training reservation. All sections of animal '+engine.animal(state.frame.entry)+' follow this setting.')}catch(Exception ex){status.setText(ex.getMessage())}}

 dapiSource.setOnAction{if(state.frame!=null&&!state.busy&&!state.configuring){activeProfile.call().dapiVoteSource=dapiSource.getValue();paintPreview.call()}}

 metric.setOnAction{if(!state.configuring){configure.call();paintPreview.call()}}

 slider.valueProperty().addListener({obs,oldValue,newValue->

  if(state.configuring||state.frame==null||state.busy||currentMode().readOnly==true)return

  def m=currentMode();double value=newValue.doubleValue();cutoff.setText(Double.toString(value))

  if(m.kind=='vote')activeProfile.call()[m.target+'Cutoff']=value

  else if(m.kind!='combined')activeProfile.call().filters[m.id].cutoff=value

  paintPreview.call()

 } as ChangeListener)

 cutoff.setOnAction{if(currentMode().readOnly==true)return;try{double value=Double.parseDouble(cutoff.getText());if(!Double.isFinite(value)||(currentMode().bounded&&(value<0||value>1)))throw new IllegalArgumentException('Use a finite value; vote cutoffs are between 0 and 1.');if(value<slider.getMin())slider.setMin(value);if(value>slider.getMax())slider.setMax(value);slider.setValue(value)}catch(Exception ex){status.setText('Enter a valid numeric cutoff.')}}

 useFilter.setOnAction{if(state.frame!=null&&!state.configuring){def m=currentMode();if(m.readOnly==true)return;if(m.kind=='vote')engine.useClassifier(activeProfile.call(),m.target,useFilter.isSelected());else if(m.kind!='combined'){activeProfile.call().filters[m.id].active=useFilter.isSelected();activeProfile.call().filters[m.id].reviewOnly=false};paintPreview.call()}}

 show.setOnAction{metric.getSelectionModel().select(0);configure.call();paintPreview.call()}

 original.setOnAction{if(!state.busy){try{saveCurrent.call();state.closeAll.call()}catch(Exception ex){status.setText(ex.getMessage())}}}

 reload.setOnAction{try{if(state.frame!=null)saveCurrent.call();load.call()}catch(Exception ex){status.setText(ex.getMessage())}}

 saveSettings.setOnAction{try{saveCurrent.call()}catch(Exception ex){status.setText(ex.getMessage())}}

 def displayChannels={String marker->

  try{

   def display=viewer.getImageDisplay()

   def keep=(marker=='Double' ? engine.primaryPair().collect{engine.channel(it)} : marker=='Parvalbumin' ? [engine.channel('DAPI'),engine.channel('Parvalbumin')] : [engine.channel(marker)]) as Set

   new ArrayList(display.availableChannels()).each{info->

    String name=viewer.getImageData().getServer().getMetadata().getChannels()[info.getChannel()].getName()

    display.setChannelSelected(info,name in keep)

   }

   viewer.repaint()

   status.setText('Viewing '+keep.join(' + ')+'. Display changes do not change measurements or counts.')

  }catch(Exception ex){status.setText(ex.getMessage())}

 }

 showMarker.setOnAction{displayChannels.call(target.getValue())}

 showPV.setOnAction{displayChannels.call('Parvalbumin')}

 target.setOnAction{if(!state.configuring)displayChannels.call(target.getValue())}

 state.showMarkerChannels={displayChannels.call(target.getValue())};state.displayChannels=displayChannels

 def label={String truth->

  try{

   if(state.frame==null)throw new IllegalStateException('Load an image.')

   def selected=state.frame.data.getHierarchy().getSelectionModel().getSelectedObjects().findAll{it.isCell()}

   def ids=activeRows.call()*.id as Set

   if(selected.isEmpty()||selected.any{!(it.getID().toString() in ids)})throw new IllegalStateException('Select one or more detected cells inside the selected region first (double-click a nucleus or use the detection measurements table).')

   selected.each{c->String key='P2.truth.'+target.getValue();if(truth==null){c.getMetadata().remove(key);c.getMetadata().remove(key+'.source');c.metadata.remove(key+'.revision')}else{c.getMetadata().put(key,truth);c.getMetadata().put(key+'.source','User labelled existing nucleus');c.metadata.put(key+'.revision',((cfg.channelRevisions?:[:])[target.value]?:0).toString())}}

   state.frame.data.setChanged(true);refreshLabels.call();status.setText('Labelled '+selected.size()+' cell(s) for '+target.getValue()+'. Counts are unchanged. Save labels before leaving this image.')

  }catch(Exception ex){status.setText(ex.getMessage())}

 }

 positive.setOnAction{label.call('positive')};negative.setOnAction{label.call('negative')};uncertain.setOnAction{label.call('uncertain')};remove.setOnAction{label.call(null)}

 saveLabels.setOnAction{try{engine.saveLabels(project,state.frame.entry,state.frame.data);refreshLabels.call();status.setText('Human labels saved. No classifier was retrained and counts are unchanged.')}catch(Exception ex){status.setText(ex.getMessage())}}

 importDapi.setOnAction{

  if(state.frame==null)return

  int n=0

  activeRows.call().each{r->if(r.manualDAPI&&r.savedDAPI in ['count','ignore']){r.cell.getMetadata().put('P2.truth.DAPI',r.savedDAPI=='count'?'positive':'negative');r.cell.getMetadata().put('P2.truth.DAPI.source','User class correction relative to preserved automatic state');n++}}

  state.frame.data.setChanged(true);refreshLabels.call();status.setText('Imported '+n+' previous DAPI corrections as training labels. Add clear examples from other animals; do not train only on uncertain cases. Counts unchanged.')

 }


 def phase={String message->state.operation.report(message)}
 def background={String text,Closure task,Closure done->
  if(state.busy)return
  def controls=[metric,regionChoice,slider,cutoff,useFilter,dapiSource,prepareDAPI,updateMeasurements,saveSettings,applyDAPI,applyCF,applyMC,apply,train,export,original,reload,copyDAPI]+markerButtons.values().toList()
  def disabled=controls.collect{it.isDisable()}
  controls.each{it.setDisable(true)}
  def unlock={controls.eachWithIndex{node,i->node.setDisable(disabled[i])};if(state.uiRefresh!=null)state.uiRefresh.call()}
  state.busy=true;state.operation.start(text)
  if(state.uiRefresh!=null)state.uiRefresh.call()
  status.setText(text)
  try{
   executor.submit({
    try{
     def result=task.call()
     Platform.runLater({
      state.busy=false;unlock.call()
      if(!state.closed){
       try{state.operation.report('Refreshing the preview...');done.call(result);state.operation.complete()}
       catch(Throwable ex){status.setText(ex.getMessage()?:ex.toString());state.operation.fail(ex.getMessage()?:ex.toString())}
      }
     } as Runnable)
    }catch(Throwable ex){
     Platform.runLater({state.busy=false;unlock.call();if(!state.closed){status.setText(ex.getMessage()?:ex.toString());state.operation.fail(ex.getMessage()?:ex.toString())}} as Runnable)
    }
   } as Runnable)
  }catch(Throwable ex){state.busy=false;unlock.call();status.setText(ex.getMessage()?:ex.toString());state.operation.fail(ex.getMessage()?:ex.toString())}
 }
 state.runBackground=background
 state.correctSelectedCell={String channel,String region,Boolean callPositive,Closure showResult->
  if(state.busy||state.closed||state.frame==null)return
  def f=state.frame
  if(!f.data.is(viewer.getImageData()))throw new IllegalStateException('Reload the current image before correcting a cell.')
  def selection=f.data.getHierarchy().getSelectionModel().getSelectedObjects()
  def selected=selection.size()==1?selection.iterator().next():null
  def row=selected?.isCell()?f.rows.find{it.cell.is(selected)}:null
  if(row==null||(region!=null&&row.regionKey!=region))throw new IllegalStateException('Select a single detected cell in the previewed annotation. Double-click its nucleus in QuPath, or select its row in the detection measurements table.')
  String channelName=engine.label(channel)
  background.call('Saving a '+channelName+' correction on '+f.entry.getImageName()+'...',{
   fxCall{
    if(!f.data.is(viewer.getImageData()))throw new IllegalStateException('Return to '+f.entry.getImageName()+' before correcting the cell.')
    engine.markerApplications(project).correctCell(engine,project,f.entry,f.data,row,f.models,channel,callPositive)
   }
  },{ignored->
   if(f.is(state.frame)&&f.data.is(viewer.getImageData())){
    row.manualCalls=engine.manualCalls(row.cell)
    row.savedDAPI=engine.savedDAPI(row.cell)
    row.manualDAPI=engine.manualDAPI(row.cell)
    showResult.call()
   }
   String message=callPositive==null?'Cleared the '+channelName+' correction':channel=='DAPI'?'Saved a DAPI exclusion':'Saved a '+channelName+(callPositive?'-positive':'-negative')+' correction'
   status.setText(message+' for one cell in '+row.regionKey+' on '+f.entry.getImageName()+'.')
  })
 }

 train.setOnAction{

  try{

   state.beforeTrain?.call(target.getValue())
   saveCurrent.call()

   engine.saveLabels(project,state.frame.entry,state.frame.data)

   String selectedTarget=target.getValue()

   background.call('Training '+selectedTarget+' from saved human labels only...', {engine.train(project,selectedTarget)}, {r->load.call();status.setText('Saved '+selectedTarget+' classifier: '+r.nuclei+' nuclei from '+r.animals.size()+' animal(s). Development model, not independent validation. Add training examples on more animals before general use.')})

  }catch(Exception ex){status.setText(ex.getMessage())}

 }

 copyDAPI.setOnAction{

  try{

   if(state.busy)throw new IllegalStateException('Wait for the current operation.')

   def p=saveCurrent.call(),f=state.frame,source=regionChoice.getValue()

   def targets=engine.regions(f.data).collect{engine.regionKey(it)}.findAll{it!=source}

   def result=engine.copyDAPIToRegions(p,source,targets)

   saveCurrent.call()

   metric.getSelectionModel().select(0)

   load.call()

   status.setText('Copied '+result.copiedCutoffs+' DAPI cutoffs from '+source+' to '+result.targets.join(', ')+'. Review each region and adjust independently, then Apply DAPI QC only. No detections were rerun.')

  }catch(Exception ex){status.setText(ex.getMessage())}

 }


 applyDAPI.setOnAction{
  try{
   def p=saveCurrent.call(),f=state.frame
   background.call('Applying DAPI QC to '+f.entry.getImageName()+' only...',{
    fxCall{if(viewer.getImageData()!=f.data)throw new IllegalStateException('Return to '+f.entry.getImageName()+' before applying.')}
    imageActions.dapi(engine,project,f.entry,f.data,f.rows,cfg,p,f.models,phase)
   },{result->
    load.call()
    if(state.frame!=null)state.windows.DAPI.metric.setValue(state.modeDefinitions.find{it.target=='DAPI'&&it.kind=='combined'}.name)
    status.setText('Applied '+result.appliedRegions.join(', ')+': '+result.count+' count, '+result.ignore+' ignore, '+result.review+' missing/manual review. Showing the combined DAPI result.')
   })
  }catch(Throwable ex){status.setText(ex.getMessage()?:ex.toString());state.operation.fail(ex.getMessage()?:ex.toString())}
 }
 markerButtons.each{t,button->
  button.setOnAction{
   try{
    def p=saveCurrent.call(),f=state.frame
    def keys=state.markerApplyRegions.call(t)
    background.call('Applying '+engine.label(t)+' to '+f.entry.getImageName()+' only...',{
     fxCall{if(viewer.getImageData()!=f.data)throw new IllegalStateException('Return to '+f.entry.getImageName()+' before applying.')}
     imageActions.marker(engine,project,f.entry,f.data,f.rows,cfg,p,f.models,t,keys,phase)
    },{result->
     load.call()
     if(state.frame!=null&&state.frame.entry.getID().toString()==result.entryID)state.windows[t].metric.setValue(state.modeDefinitions.find{it.target==t&&it.kind=='combined'}.name)
     status.setText('Saved '+result.marker+' on '+result.image+' only: '+result.regions.join(', ')+'. Use Export all saved results when ready.')
    })
   }catch(Throwable ex){status.setText(ex.getMessage()?:ex.toString());state.operation.fail(ex.getMessage()?:ex.toString())}
  }
 }
 apply.setOnAction{
  try{
   def p=saveCurrent.call(),f=state.frame
   background.call('Applying full analysis to '+f.entry.getImageName()+' only...',{
    fxCall{if(viewer.getImageData()!=f.data)throw new IllegalStateException('Return to '+f.entry.getImageName()+' before applying.')}
    imageActions.full(engine,project,f.entry,f.data,f.rows,cfg,p,f.models,phase)
   },{result->
    load.call()
    if(state.frame!=null&&state.frame.entry.getID().toString()==result.entryID&&state.windows.Double!=null)state.windows.Double.metric.setValue(state.modeDefinitions.find{it.target=='Double'&&it.kind=='combined'}.name)
    status.setText('Saved full analysis on '+result.image+' only. Use Export all saved results when ready.')
   })
  }catch(Throwable ex){status.setText(ex.getMessage()?:ex.toString());state.operation.fail(ex.getMessage()?:ex.toString())}
 }

 export.setOnAction{
  try{
   def fresh=engine.settings(project)
   def changes=workingChanges.call(fresh)
   if(!changes.isEmpty()){
    String channels=changedChannelLabels.call(changes)
    if(confirmScoring.call('Save your slider changes?','The current image has unsaved '+channels+' settings. Save the settings, then apply those channels before exporting.','Save settings')){
     saveCurrent.call()
     status.setText('Settings saved. Apply '+channels+' on this image, then export.')
    }
    return
   }
   def pending=engine.markerApplications(project).exportWarnings(engine,project,fresh)
   if(!pending.isEmpty()){
    def affected=pending.take(6).collect{item->
     String regions=item.regions.size()==1?'1 region':item.regions.size()+' regions'
     'Rat #'+item.animal+' — '+changedChannelLabels.call(item.regions)+' ('+regions+')'
    }
    if(pending.size()>affected.size())affected<<'Plus '+(pending.size()-affected.size())+' more images'
    String message='The CSV will have blanks for settings saved after the last Apply. Return to the preview to apply the affected channels.\n\n'+affected.join('\n')
    if(!confirmScoring.call('Some saved settings still need to be applied',message,'Export with blanks'))return
   }
   background.call('Exporting saved, applied images only...', {engine.exportSaved(project,phase)}, {r->status.setText('Saved '+r.sideRows+' side rows. '+(r.workbook?'Excel: '+r.workbook:'CSV: '+r.file)+'; no detection or classification rerun.')})
  }catch(Exception ex){status.setText(ex.getMessage()?:ex.toString());state.operation.fail(ex.getMessage()?:ex.toString())}
 }

 regionChoice.setOnAction{

  if(state.configuring||state.frame==null||state.busy)return

  configure.call();refreshLabels.call();paintPreview.call()

  def ann=engine.regions(state.frame.data).find{engine.regionKey(it)==regionChoice.getValue()}

  if(ann!=null)viewer.setCenterPixelLocation(ann.getROI().getCentroidX(),ann.getROI().getCentroidY())

  status.setText('Editing '+regionChoice.getValue()+' only. Other regions retain their settings.')

 }

 chooseImage.setOnAction{try{saveCurrent.call();engine.selectImage(project,state.frame.entry);load.call();status.setText('Selected this image as the single analysis image for animal '+engine.animal(state.frame.entry)+'.')}catch(Exception ex){status.setText(ex.getMessage())}}

 updateMeasurements.setOnAction{
  try{
   saveCurrent.call();def f=state.frame
   background.call('Measuring existing cells; outlines and saved counts are preserved.',{signals.prepare(project,f.entry,f.data,engine,preparer,{String message->state.operation.report(message);Platform.runLater({status.setText(message)} as Runnable)})},{result->
    if(viewer.getImageData()!=f.data){status.setText('Measured copy retained at '+result.run+'. Return to the original image before merging.');return}
    def added=signals.merge(project,f.entry,f.data,engine,preparer,result)
    load.call();status.setText(added.fields==0?'No new fluorescence measurements were needed. Nuclei and saved counts were preserved.':'Added '+added.fields+' measurements to '+added.cells+' existing cells. Outlines, labels and saved counts were preserved; new filters remain optional.')
   })
  }catch(Throwable ex){status.setText(ex.getMessage()?:ex.toString())}
 }
 prepareDAPI.setOnAction{

  try{

   def f=state.frame

   if(f==null)throw new IllegalStateException('Load an image first.')

   background.call('Preparing missing regions on a separate copy; reviewed nuclei are preserved.',{preparer.prepare(project,f.entry,f.data,engine,false)}, {result->

    if(viewer.getImageData()!=f.data){status.setText('Prepared copy retained at '+result.run+'. Return to the original image to merge.');return}

    preparer.merge(project,f.entry,f.data,engine,result)

    load.call();status.setText('Prepared '+result.regions.join(', ')+'. Existing reviewed regions were preserved. New DAPI QC decisions are provisional and need review.')

   })

  }catch(Exception ex){status.setText(ex.getMessage())}

 }

 def live=new VBox(10,title,health,new HBox(8,new Label('Region to adjust / copy from'),regionChoice),copyDAPI,chooseImage,prepareDAPI,metric,help,parameterCounts,slider,new HBox(8,new Label('Cutoff'),cutoff),useFilter,counts,new HBox(8,show,original,reload),new HBox(8,saveSettings,applyDAPI,apply),export)

 def labels=new VBox(10,new Label('Choose the region in Image scoring, then select a target and label detected nuclei.'),target,new HBox(8,showMarker,showPV),new HBox(8,positive,negative),new HBox(8,uncertain,remove),saveLabels,labelInfo,importDapi,heldout,train,new Label('Keep whole animals out of training. Start with clear examples plus difficult cases across several animals.'))

 def dapi=new VBox(10,new Label('DAPI is counted when it passes every enabled DAPI cutoff in its region. The original automatic count/ignore/review state is an audit record only.'),new Label('Count-vote measurement source'),dapiSource,new Label('saved = original classifier vote measurements. trained = votes from your new DAPI classifier. In both cases the visible cutoffs determine acceptance.\nExplicit manual corrections and artifact masks retain priority. Regions with no enabled DAPI cutoffs stay pending.\nClosing retains settings and shows the last applied classes. Apply DAPI QC only commits changes. Point annotations do not add detected cells.'))

 def tabs=new TabPane()

 [[name:'Image scoring',node:live],[name:'Labels and training',node:labels],[name:'DAPI settings',node:dapi]].each{x->x.node.setPadding(new Insets(12));def scroll=new ScrollPane(x.node);scroll.setFitToWidth(true);def tab=new Tab(x.name,scroll);tab.setClosable(false);tabs.getTabs().add(tab)}

 def box=new VBox(10,tabs,status);box.setPadding(new Insets(12));VBox.setVgrow(tabs,Priority.ALWAYS)

 stage.initOwner(app.getStage());stage.setTitle('ICHNOS | Analysis preview');stage.setScene(new Scene(box,920,760))

 def listener={obs,oldData,newData->if(!state.closed&&!state.busy){try{if(state.frame!=null)saveCurrent.call(true)}catch(Exception ex){status.setText('Could not retain previous image settings: '+ex.getMessage())};load.call()}} as ChangeListener

 viewer.imageDataProperty().addListener(listener)

 stage.setOnCloseRequest{event->

  if(state.busy){status.setText('Wait for the current operation to finish before closing.');event.consume();return}

  try{if(state.frame!=null)saveCurrent.call()}catch(Exception ex){status.setText('Settings could not be saved: '+ex.getMessage());event.consume()}

 }

 def dispose={

  if(state.closed)return

  if(!state.skipSaveOnClose&&!state.busy&&state.frame!=null){try{saveCurrent.call(true)}catch(Exception ex){System.err.println('Preview settings could not be retained: '+ex.getMessage())}}

  state.closed=true;visibilityProperties.each{it.removeListener(visibilityListener)};state.intro?.finish?.call();state.operation.dispose();clearOverlay.call()

  viewer.getOverlayOptions().setShowDetections(true);viewer.repaint()

  viewer.imageDataProperty().removeListener(listener);executor.shutdown();app.getStage().getProperties().remove('P2_IMAGE_PREVIEW')
  // Closed windows can remain reachable from JavaFX; release their large preview caches.
  state.frame=null;state.previewClassVisible=null;state.visiblePreviewIds=null

 }

 stage.setOnHidden{dispose.call()}

 state.reopenPreview={new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/AnalysisPreview.groovy').toFile())}
 state.dispose=dispose;state.engine=engine;state.project=project;state.viewer=viewer

 state.configure=configure;state.paint=paintPreview;state.refreshLabels=refreshLabels

 state.controls=[metric:metric,slider:slider,cutoff:cutoff,useFilter:useFilter,region:regionChoice,target:target,dapiSource:dapiSource,heldout:heldout]

 state.actions=markerButtons.findAll{k,v->!(k in ['cFos','mCherry'])}.collectEntries{k,v->[('apply_'+k):v]}+[chooseImage:chooseImage,prepareDAPI:prepareDAPI,updateMeasurements:updateMeasurements,saveSettings:saveSettings,applyDAPI:applyDAPI,applyCF:applyCF,applyMC:applyMC,apply:apply,export:export,reload:reload,original:original,positive:positive,negative:negative,uncertain:uncertain,remove:remove,saveLabels:saveLabels,train:train,importDapi:importDapi,showPV:showPV]

 state.labels=[title:title,health:health,counts:counts,status:status,labelInfo:labelInfo]

 state.activate={String region,String name,String channel->

  if(state.busy||state.closed||state.frame==null)return

  state.configuring=true

  try{

   if(region in regionChoice.getItems())regionChoice.setValue(region)

   if(name in metric.getItems())metric.setValue(name)

   if(channel in target.getItems())target.setValue(channel)

  }finally{state.configuring=false}

  configure.call();refreshLabels.call();paintPreview.call()

 }

 state.load=load;state.clear=clearOverlay;state.saveSettings=saveCurrent;state.metric=metric;state.slider=slider;state.status=status;state.modeDefinitions=modes;state.regionChoice=regionChoice;state.target=target

 app.getStage().getProperties().put('P2_IMAGE_PREVIEW',state)

 load.call()

 if(state.frame!=null&&resume.data!=null&&resume.data.is(state.frame.data)){

  if(resume.region in regionChoice.getItems())regionChoice.setValue(resume.region)

  def restoredMetric=resume.metric=='DAPI QC: saved classifier count vote'?'DAPI QC: classifier count-vote minimum':resume.metric

  if(restoredMetric in metric.getItems())metric.setValue(restoredMetric)

  if(resume.target in target.getItems())target.setValue(resume.target)

  state.resumeViews=resume.views;state.resumeTab=resume.activeTab

  resume=[:]

  status.setText('Preview updated: each parameter shows its own pass/fail. Apply DAPI QC only saves the combined enabled filters. Your values were preserved.')

 }

 def windows=new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/ChannelPreview.groovy').toFile())

 windows.open(app,state)

 // QuPath prints non-null script results; never return the full preview state.
 null

}

return null

