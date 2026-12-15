
import java.nio.file.*
import javafx.application.Platform
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.geometry.Insets
import javafx.stage.Stage
import javafx.stage.Modality
import java.util.concurrent.Executors

class ICHNOSImageTransfer {
 static List roles(String channel,core=null){
  if(core!=null){if(!(channel in core.analysisTabs()+['All']))throw new IllegalArgumentException('Choose a settings tab.');return channel=='All'?core.TARGETS:channel=='Double'?core.primaryPair():[channel]}
  if(!(channel in ['DAPI','cFos','mCherry','Double','All']))throw new IllegalArgumentException('Choose a settings tab.')
  channel=='All'? ['DAPI','cFos','mCherry']:channel=='Double' ? ['cFos','mCherry'] : [channel]
 }
 static void copyInto(core,Map destination,Map source,String channel){
  def wanted=roles(channel,core)
  destination.filters=new LinkedHashMap(destination.filters.findAll{k,r->!(r.target in wanted)})
  destination.filters.putAll(core.readCopy(source.filters.findAll{k,r->r.target in wanted&&!core.legacyMarkerGeometry(k,r)}))
  if('DAPI' in wanted){destination.dapiSource='filters';destination.dapiVoteSource=source.dapiVoteSource}
  wanted.findAll{it!='DAPI'}.each{destination[it+'Cutoff']=source[it+'Cutoff'];core.useClassifier(destination,it,core.markerMode(source,it)=='classifier')}
  core.validateProfile(destination)
 }
 static def helper(project,core,Map helpers,String name){
  if(!helpers.containsKey(name))helpers[name]=new GroovyShell(core.getClassLoader()).evaluate(project.getPath().getParent().resolve('scripts/ichnos/'+name+'.groovy').toFile())
  helpers[name]
 }
 static Map ensureReady(project,core,entry,data,Map cfg,Map p,String channel,List keys,Map models,boolean automatic,Map helpers,Closure progress){
  def wanted=roles(channel,core),prepared=[],measured=[]
  if(channel!='DAPI')core.requireMarkers(data,p,models,wanted.findAll{it!='DAPI'},keys)
  def rows=core.rows(data),prep=core.preparation(data,rows)
  def missing=keys.findAll{prep[it]?.status in ['NEEDS_DAPI','LEGACY_DETECTIONS_NEED_PREPARATION','NEEDS_DAPI_REFRESH']}
  if(missing&&automatic){
   progress?.call('Preparing DAPI on '+entry.getImageName()+': '+missing.join(', '))
   def detector=helper(project,core,helpers,'DapiPreparation')
   def result=detector.prepare(project,entry,data,core,false,missing)
   detector.merge(project,entry,data,core,result)
   prepared.addAll(result.regions);rows=core.rows(data);prep=core.preparation(data,rows)
  }
  def targets=rows.findAll{it.regionKey in keys}
  if(automatic&&(keys.any{prep[it]?.status=='MISSING_MEASUREMENTS'}||core.unmeasuredSignalFilters(targets,p,(wanted+['DAPI']).unique()))){
   progress?.call('Updating measurements on '+entry.getImageName())
   def signals=helper(project,core,helpers,'SignalMeasurements')
   def result=signals.prepare(project,entry,data,core,null,progress,keys)
   if(result.regions){signals.merge(project,entry,data,core,null,result);measured.addAll(result.regions)}
   rows=core.rows(data);prep=core.preparation(data,rows);targets=rows.findAll{it.regionKey in keys}
  }
  def notReady=keys.findAll{prep[it]?.status!='READY'}
  if(notReady)throw new IllegalStateException('DAPI preparation is required: '+notReady.collect{it+' ('+prep[it]?.status+')'}.join('; '))
  if('DAPI' in wanted){
   core.requireSignalMeasurements(targets,p,['DAPI'])
   core.score(rows.findAll{it.regionKey in keys},p,models)
   if(channel=='All')core.requireSignalMeasurements(targets.findAll{it.dapi=='count'},p,core.markerTargets())
  }else{
   core.score(rows.findAll{it.regionKey in keys},p,models)
   def api=core.markerApplications(project),components=api.components(core,entry,core.regions(data).collect{core.regionKey(it)})
   def needDAPI=keys.findAll{k->
    def saved=components[k]?.DAPI
    saved==null||(saved.signature!=null&&saved.signature!=api.signature(core,core.regionProfile(p,k),'DAPI',cfg))||rows.findAll{it.regionKey==k}.any{it.cell.getMetadata().get('P2.dapi.state')!=it.dapi}
   }
   if(needDAPI&&automatic){
    progress?.call('Applying saved DAPI rules on '+entry.getImageName())
    core.applyDAPI(project,entry,data,rows,cfg,p,needDAPI)
    rows=core.rows(data);core.score(rows.findAll{it.regionKey in keys},p,models)
   }
   wanted.each{t->api.verify(core,entry,data,rows,cfg,p,t,keys)}
  }
  [rows:rows,preparedRegions:prepared,measuredRegions:measured]
 }
 static Map transfer(project,core,Map sourceProfile,String sourceID,String sourceRegion,String channel,Collection imageIDs,Collection regionKeys,boolean applyNow=false,Closure progress=null,boolean automaticPreparation=true,currentData=null){
  def cfg=core.settings(project),before=core.readCopy(cfg),path=core.statePath(project,'settings.json')
  def initialHash=core.hash(path),wanted=roles(channel,core)
  if(channel!='All'&&!(sourceRegion in core.REGION_KEYS))throw new IllegalArgumentException('Choose a valid source region.')
  def frozen=core.normalizeProfile(core.readCopy(sourceProfile))
  def source=channel=='All'?null:core.readCopy(core.regionProfile(frozen,sourceRegion))
  if(channel=='DAPI'&&core.dapiFilters(source).isEmpty())throw new IllegalArgumentException('Enable at least one source nucleus QC cutoff.')
  def ids=imageIDs.collect{it.toString()}.unique(),keys=regionKeys.collect{it.toString()}.unique()
  if(ids.isEmpty()||keys.isEmpty())throw new IllegalArgumentException('Select destination images and regions.')
  if(channel!='All'&&sourceID in ids)throw new IllegalArgumentException('Use Copy to other regions for the current image.')
  if(channel=='All'&&sourceID in ids&&currentData==null)throw new IllegalArgumentException('Keep the source image open to include it in the batch.')
  if(keys.any{!(it in core.REGION_KEYS)})throw new IllegalArgumentException('Unknown destination region.')
  def entries=project.getImageList().findAll{it.getID().toString() in ids}
  if(entries.size()!=ids.size())throw new IllegalArgumentException('A chosen image is no longer in this project.')
  def models=applyNow?core.loadModels(project.getPath().getParent(),cfg):[:]
  if(channel=='All')keys.each{k->
   if(!frozen.regions.containsKey(k))throw new IllegalArgumentException('No source settings for '+k+'.')
   def rp=core.regionProfile(frozen,k)
   if(core.dapiFilters(rp).isEmpty())throw new IllegalArgumentException('Enable a DAPI QC cutoff in '+k+'.')
   if(applyNow)core.markerTargets().each{role->
    if(!core.markerConfigured(rp,role,models))throw new IllegalArgumentException('Configure '+core.label(role)+' in source region '+k+' before applying all settings.')
   }
  }
  def report=[],eligible=[],changed=[]
  def live={entry->channel=='All'&&currentData!=null&&entry.getID().toString()==sourceID}
  entries.eachWithIndex{entry,index->
   progress?.call('Checking image '+(index+1)+'/'+entries.size()+': '+entry.getImageName())
   def isLive=live.call(entry),data=isLive?currentData:entry.readImageData()
   try{
    if(!data.getHierarchy().getAnnotationObjects().any{it.getROI()?.isArea()&&core.regionKey(it)!=null}){report<<[entryID:entry.getID().toString(),image:entry.getImageName(),status:'SKIPPED_NO_MATCHING_REGION',missingRegions:keys];return}
    def present=core.regions(data).collect{core.regionKey(it)},targets=keys.findAll{it in present}
    if(targets.isEmpty()){report<<[entryID:entry.getID().toString(),image:entry.getImageName(),status:'SKIPPED_NO_MATCHING_REGION',missingRegions:keys];return}
    def p=core.profile(cfg,entry),signature=core.profileSignature(p)
    targets.each{key->copyInto(core,core.regionProfile(p,key),channel=='All'?core.regionProfile(frozen,key):source,channel)}
    boolean differs=cfg.images[entry.getID()]==null||core.profileSignature(p)!=signature
    p.revision=((cfg.images[entry.getID()]?.revision?:0) as int)+(differs?1:0)
    p.image=entry.getImageName();p.animal=core.animal(entry)
    cfg.images[entry.getID()]=p;eligible<<entry;if(differs)changed<<entry.getID().toString()
    report<<[entryID:entry.getID().toString(),image:entry.getImageName(),regions:targets,missingRegions:keys.findAll{!(it in present)},keptRegions:channel=='All'?present.findAll{!(it in keys)}:[],changed:differs,status:'SETTINGS_READY']
   }finally{if(!isLive)data.getServer().close()}
  }
  if(eligible.isEmpty())throw new IllegalStateException('None of the chosen images contains a chosen region.')
  def run=core.statePath(project,'transfers/'+core.stamp())
  core.json(run.resolve('settings_before.json'),before)
  def result=[sourceEntry:sourceID,sourceRegion:channel=='All'?'MATCH_BY_NAME':sourceRegion,sourceRegions:channel=='All'?keys:[sourceRegion],channel:channel=='All'?'All settings':core.label(channel),roles:wanted,applyNow:applyNow,automaticPreparation:automaticPreparation,images:report,settingsChanged:changed,applied:[],run:run.toString(),status:'PLANNED']
  core.json(run.resolve('report.json'),result)
  if(channel=='All'&&currentData!=null&&sourceID in ids){
   boolean wasChanged=currentData.isChanged()
   try{qupath.lib.io.PathIO.writeImageData(run.resolve('source_before_live.qpdata'),currentData)}
   finally{currentData.setChanged(wasChanged)}
  }
  if(core.hash(path)!=initialHash)throw new IllegalStateException('Settings changed during checking. Nothing copied; run again with the latest settings.')
  core.configApi.save(project,cfg)
  result.status='SETTINGS_SAVED';core.json(run.resolve('report.json'),result)
  if(applyNow){
   def helpers=[:]
   eligible.eachWithIndex{entry,index->
    def item=report.find{it.entryID==entry.getID().toString()}
    def data=null
    try{
     if(!core.selected(cfg,entry))throw new IllegalStateException('Select this as the analysis image for its animal before applying.')
     progress?.call('Updating image '+(index+1)+'/'+eligible.size()+': '+entry.getImageName())
     item.status='RUNNING';core.json(run.resolve('report.json'),result)
     data=live.call(entry)?currentData:entry.readImageData()
     def p=core.profile(cfg,entry),prepared=ensureReady(project,core,entry,data,cfg,p,channel,item.regions,models,automaticPreparation,helpers,progress)
     item.preparedRegions=prepared.preparedRegions;item.measuredRegions=prepared.measuredRegions;item.appliedRoles=[]
     if('DAPI' in wanted){
      item.counts=core.applyDAPI(project,entry,data,prepared.rows,cfg,p,item.regions);item.appliedRoles<<'DAPI'
      if(channel=='All'){prepared.rows=core.rows(data);core.score(prepared.rows.findAll{it.regionKey in item.regions},p,models)}
     }
     item.markerResults=[:]
     wanted.findAll{it!='DAPI'}.each{role->
      progress?.call('Applying '+core.label(role)+' on '+entry.getImageName())
      item.markerResults[role]=core.applyMarker(project,entry,data,prepared.rows,cfg,p,role,item.regions);item.appliedRoles<<role
     }
     result.applied<<entry.getID().toString()
     boolean needsReview=(item.counts?.review?:0)>0||item.markerResults.values().any{(it.unscored?:0)>0}
     item.status=needsReview?'APPLIED_REVIEW_NEEDED':'APPLIED'
    }catch(Exception ex){
     item.status='PENDING';item.error=ex.getMessage()?:ex.toString()
    }finally{
     if(data!=null&&!live.call(entry))data.getServer().close();data=null;core.json(run.resolve('report.json'),result)
    }
   }
  }else report.findAll{it.status=='SETTINGS_READY'}.each{it.status='SETTINGS_SAVED_ONLY'}
  result.savedImages=eligible.size();result.skippedImages=report.count{it.status.startsWith('SKIPPED')}
  result.pendingImages=report.count{it.status=='PENDING'};result.reviewImages=report.count{it.status=='APPLIED_REVIEW_NEEDED'}
  result.keptRegions=report.sum{(it.keptRegions?:[]).size()}?:0
  result.status=result.pendingImages?'COMPLETE_WITH_PENDING':'COMPLETE'
  if(channel=='All'&&applyNow&&!result.applied.isEmpty()){
   progress?.call('Updating the unified CSV from saved counts...')
   try{result.csv=core.exportSaved(project,progress)}
   catch(Exception ex){result.exportError=ex.getMessage()?:ex.toString();result.status='COMPLETE_WITH_EXPORT_ERROR'}
  }
  core.json(run.resolve('report.json'),result);result
 }

 static Stage open(app,Map s,String initialChannel,String initialRegion){
  if(s.transferStage?.isShowing()){s.transferStage.toFront();return s.transferStage}
  def e=s.engine,sourceID=s.frame.entry.getID().toString(),stage=new Stage()
  stage.initOwner(s.previewStage);stage.initModality(Modality.WINDOW_MODAL)
  stage.setTitle('ICHNOS | Apply settings to images')
  def heading=new Label('Apply settings to other images');heading.getStyleClass().add('preview-heading')
  def sourceLabel=new Label(s.frame.entry.getImageName());sourceLabel.setWrapText(true)
  def note=new Label('Choose one settings group and source region, then choose destination images and regions. Each image uses its own nuclei. Only the chosen settings are copied; saved results are updated automatically.');note.setWrapText(true);note.getStyleClass().add('preview-muted')
  def channel=new ComboBox<String>();def channels=e.analysisTabs()+['All']
  def label={String role->role=='All'?'All settings':e.label(role)}
  channel.getItems().setAll(channels.collect{label.call(it)});channel.setValue(label.call(initialChannel))
  def source=new ComboBox<String>();source.getItems().setAll(e.regions(s.frame.data).collect{e.regionKey(it)});source.setValue(initialRegion)
  def fromLabel=new Label('From region'),sourceRow=new HBox(12,new Label('Settings'),channel,fromLabel,source)
  def sourceKeys=e.regions(s.frame.data).collect{e.regionKey(it)}
  def regionChecks=[:],regions=new FlowPane(12d,8d)
  e.REGION_KEYS.each{key->def c=new CheckBox(key);c.setMnemonicParsing(false);c.setSelected(key==initialRegion);regionChecks[key]=c;regions.getChildren().add(c)}
  def allRegions=new Button('All regions'),matchingRegion=new Button('Source region only')
  allRegions.setOnAction{regionChecks.values().each{it.setSelected(!it.isDisable())}}
  matchingRegion.setOnAction{regionChecks.each{k,c->c.setSelected(k==source.getValue())}}
  def imageChecks=[:],images=new VBox(8),cfg=e.settings(s.project)
  def entries=new ArrayList(s.project.getImageList()).sort{a,b->e.compareSubjects(e.animal(a),e.animal(b))?:a.getImageName()<=>b.getImageName()}
  def selectedLabel=new Label()
  def update={->selectedLabel.setText(imageChecks.values().count{it.isVisible()&&it.isSelected()}+' of '+imageChecks.values().count{it.isVisible()}+' images selected')}
  entries.each{entry->
   def chosen=e.selected(cfg,entry),c=new CheckBox(entry.getImageName()+(entry.getID().toString()==sourceID?'  [current source]':'')+(chosen?'  [analysis image]':''));c.setMnemonicParsing(false);c.setWrapText(true);c.setSelected(chosen)
   c.setOnAction{update.call()};imageChecks[entry.getID().toString()]=c;images.getChildren().add(c)
  }
  def chooseAnalysis=new Button('Analysis images'),chooseAll=new Button('All other images'),clear=new Button('Clear')
  chooseAnalysis.setOnAction{entries.each{entry->imageChecks[entry.getID().toString()].setSelected(imageChecks[entry.getID().toString()].isVisible()&&e.selected(cfg,entry))};update.call()}
  chooseAll.setOnAction{imageChecks.values().each{it.setSelected(it.isVisible())};update.call()}
  clear.setOnAction{imageChecks.values().each{it.setSelected(false)};update.call()}
  update.call()
  def imageScroll=new ScrollPane(images);imageScroll.setFitToWidth(true);imageScroll.setPrefViewportHeight(210)
  def run=new Button('Apply to selected images'),cancel=new Button('Cancel');run.getStyleClass().add('primary-button')
  def apply=new CheckBox('Update detections and saved counts automatically');apply.setSelected(true)
  def automatic=new CheckBox('Prepare missing DAPI regions and measurements automatically');automatic.setSelected(true)
  def applyNote=new Label();applyNote.setWrapText(true);applyNote.getStyleClass().add('preview-muted')
  def explained=[all:null]
  def explain={->
   String role=channels[channel.getSelectionModel().getSelectedIndex()]
   boolean all=role=='All',changed=explained.all!=all
   fromLabel.setVisible(!all);fromLabel.setManaged(!all);source.setVisible(!all);source.setManaged(!all)
   matchingRegion.setVisible(!all);matchingRegion.setManaged(!all)
   allRegions.setText(all?'All source regions':'All regions')
   regionChecks.each{key,c->c.setDisable(all&&!(key in sourceKeys));if(all&&changed)c.setSelected(key in sourceKeys)}
   def sourceCheck=imageChecks[sourceID]
   if(sourceCheck!=null){sourceCheck.setVisible(all);sourceCheck.setManaged(all);if(changed)sourceCheck.setSelected(all&&e.selected(cfg,s.frame.entry))}
   chooseAll.setText(all?'All images':'All other images')
   heading.setText(all?'Apply all settings to dataset':'Apply settings to other images')
   note.setText(all?'Uses this open image as the source. Copies nucleus QC and both marker settings to matching region names. Existing nuclei are reused; only missing DAPI regions or measurements are prepared. Regions absent from the source keep their own settings and are listed in the report.':'Choose one settings group and source region, then choose destination images and regions. Each image uses its own nuclei. Only the chosen settings are copied; saved results are updated automatically.')
   explained.all=all;update.call()
   run.setText(apply.isSelected()?'Apply to selected images':'Save settings only');automatic.setDisable(!apply.isSelected())
   applyNote.setText(!apply.isSelected()?'Saves settings only. Detections and saved counts remain unchanged.':role=='All'?'Backs up settings, applies nucleus QC first, then both markers, and updates the unified CSV once at the end. Each image keeps its own annotations, cells and manual corrections.':'Updates and saves the chosen channel on each destination image. Missing DAPI preparation uses backups and preserves reviewed cells. Changing a DAPI gate resets marker results in those regions; apply the markers again afterwards.')
  }
  apply.setOnAction{explain.call()};channel.setOnAction{explain.call()};explain.call()
  def status=new Label('Missing destination regions are skipped. A backup is saved before copying.');status.setWrapText(true);status.getStyleClass().add('preview-status')
  def options=new VBox(14,sourceLabel,note,sourceRow,new Separator(),new Label('Destination regions'),regions,new HBox(8,matchingRegion,allRegions),new Separator(),new Label('Destination images'),new HBox(8,chooseAnalysis,chooseAll,clear),selectedLabel,imageScroll)
  def details=new TextArea();details.setEditable(false);details.setWrapText(true);details.setPrefRowCount(5);details.setVisible(false);details.setManaged(false)
  def buttons=new HBox(12,run,cancel),footer=new VBox(10,apply,automatic,applyNote,status,details,buttons),top=new VBox(8,heading)
  if(s.operation!=null)footer.getChildren().add(0,s.operation.view())
  options.setPadding(new Insets(6,22,18,22));footer.setPadding(new Insets(16,22,20,22));footer.getStyleClass().add('preview-footer');top.setPadding(new Insets(22))
  def scroll=new ScrollPane(options);scroll.setFitToWidth(true)
  def content=new BorderPane();content.getStyleClass().add('analysis-preview');content.setTop(top);content.setCenter(scroll);content.setBottom(footer)
  def scene=new Scene(content,790,780);scene.getStylesheets().setAll(s.previewStage.getScene().getStylesheets())
  stage.setScene(scene);stage.setMinWidth(690);stage.setMinHeight(570)
  def executor=Executors.newSingleThreadExecutor(),state=[busy:false]
  def busy={boolean value->state.busy=value;s.busy=value;options.setDisable(value);run.setDisable(value);cancel.setDisable(value);s.uiRefresh?.call()}
  cancel.setOnAction{if(!state.busy)stage.close()}
  stage.setOnCloseRequest{event->if(state.busy){event.consume();status.setText('Wait until copying finishes before closing.');}}
  stage.setOnHidden{executor.shutdown();if(s.transferStage==stage)s.transferStage=null}
  run.setOnAction{
   try{
    if(s.busy||s.closed)throw new IllegalStateException('Wait for the current operation.')
    if(s.frame.entry.getID().toString()!=sourceID||s.viewer.getImageData()!=s.frame.data)throw new IllegalStateException('Return to the source image and reload the preview.')
    def ids=imageChecks.findAll{k,c->c.isVisible()&&c.isSelected()}.keySet().toList(),keys=regionChecks.findAll{k,c->c.isSelected()}.keySet().toList()
    if(ids.isEmpty()||keys.isEmpty())throw new IllegalArgumentException('Select at least one destination image and region.')
    s.saveSettings.call()
    def snapshot=e.readCopy(s.frame.profile),from=source.getValue(),role=channels[channel.getSelectionModel().getSelectedIndex()]
    boolean applyNow=apply.isSelected(),prepareNow=automatic.isSelected()
    busy.call(true);s.operation?.start('Applying source image settings to the selected dataset...');status.setText('Checking destination images...');s.status.setText('Copying settings to other images...')
    executor.submit({
     try{
      def result=transfer(s.project,e,snapshot,sourceID,from,role,ids,keys,applyNow,{String message->s.operation?.report(message);Platform.runLater({status.setText(message);s.status.setText(message)} as Runnable)},prepareNow,role=='All'?s.frame.data:null)
      Platform.runLater({
       busy.call(false);if(result.exportError)s.operation?.fail('Images updated; CSV export needs attention: '+result.exportError);else s.operation?.complete()
       String summary=applyNow?'Applied '+label.call(role)+' to '+result.applied.size()+' images; '+result.pendingImages+' need attention; '+result.skippedImages+' skipped.':'Saved settings for '+result.savedImages+' images; counts unchanged.'
       if(!s.closed){s.load.call();s.status.setText(summary+(result.reviewImages?' '+result.reviewImages+' images contain unresolved DAPI cells.':'')+(result.csv?' Results: '+(result.csv.workbook?:result.csv.file):result.exportError?' CSV needs attention: '+result.exportError:' Export counts refreshes the CSV.')+(result.keptRegions?' '+result.keptRegions+' unmatched region(s) kept their settings.':'')+' Report: '+result.run)}
       if(result.pendingImages||result.exportError){
        status.setText(summary+' Settings are saved. The images below still need attention.')
        details.setText((result.images.findAll{it.status=='PENDING'}.collect{it.image+': '+it.error}+(result.exportError? ['CSV: '+result.exportError]:[])).join('\n'));details.setVisible(true);details.setManaged(true)
        run.setDisable(true);cancel.setText('Close')
       }else stage.close()
      } as Runnable)
     }catch(Throwable ex){
      Platform.runLater({busy.call(false);s.operation?.fail(ex.getMessage()?:ex.toString());status.setText(ex.getMessage()?:ex.toString());s.status.setText(ex.getMessage()?:ex.toString())} as Runnable)
     }
    } as Runnable)
   }catch(Throwable ex){status.setText(ex.getMessage()?:ex.toString())}
  }
  stage.getProperties().put('ICHNOSTransfer',[channel:channel,source:source,regions:regionChecks,images:imageChecks,chooseAll:chooseAll,chooseAnalysis:chooseAnalysis,clear:clear,apply:apply,automatic:automatic,details:details,run:run,status:status,state:state])
  s.transferStage=stage;stage.show();stage
 }
}
return ICHNOSImageTransfer
