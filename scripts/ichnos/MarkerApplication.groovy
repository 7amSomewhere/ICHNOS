
import qupath.lib.io.GsonTools
import qupath.lib.objects.classes.PathClass

/** Saves independent marker calls, each tied to the applied DAPI gate. */
class ICHNOSMarkerApplication {
 static String signature(core,Map rp,String t,Map cfg){
  def rules=t=='DAPI'?core.dapiFilters(rp):core.markerFilters(rp,t)
  def effective=[rules:rules.collectEntries{k,r->[(k):[measurement:r.measurement,direction:r.direction,cutoff:r.cutoff]]}]
  if(t=='DAPI'&&rules.any{k,r->r.measurement=='DAPI_count_vote'}){
   effective.voteSource=rp.dapiVoteSource
   if(rp.dapiVoteSource=='trained')effective.model=cfg.models.DAPI?.sha256
  }
  if(t!='DAPI'){
   effective.method=core.markerMode(rp,t)
   if(effective.method=='classifier'){effective.cutoff=rp[t+'Cutoff'];effective.model=cfg.models[t]?.sha256}
  }
  int revision=((cfg.channelRevisions?:[:])[t]?:0) as int;if(revision>0)effective.channelRevision=revision
  if((cfg.geometryRevision?:0)>0)effective.geometryRevision=cfg.geometryRevision
  if((cfg.detectionEpoch?:0)>0)effective.detectionEpoch=cfg.detectionEpoch
  core.profileSignature(effective)
 }
 static Map components(core,entry,Collection present){
  def raw=entry.getMetadataValue('P2.Components')
  if(raw)return GsonTools.getInstance().fromJson(raw,Map)
  boolean full=entry.getMetadataValue('P2.Applied')=='Yes'
  def dapi=(entry.getMetadataValue('P2.DAPI.AppliedRegions')?:'').split(';').findAll{it}
  if(full||entry.getMetadataValue('P2.DAPI.Applied')=='Yes')dapi=present
  present.collectEntries{key->
   def one=[:]
   if(key in dapi)one.DAPI=[legacy:true]
   if(full)core.markerTargets().each{t->one[t]=[legacy:true,model:entry.getMetadataValue('P2.Model.'+t)]}
   [(key):one]
  }
 }
 static boolean hasSaved(entry){
  entry.getMetadataValue('P2.Components')!=null||entry.getMetadataValue('P2.Applied') in ['Yes','Partial']||entry.getMetadataValue('P2.DAPI.Applied') in ['Yes','Partial']
 }
 static void persist(core,entry,Map state,Collection keys){
  entry.putMetadataValue('P2.Components',GsonTools.getInstance().toJson(state))
  core.TARGETS.each{t->
   def done=keys.findAll{state[it]?[t]!=null}
   entry.putMetadataValue('P2.'+t+'.Applied',done.isEmpty()?'No':done.size()==keys.size()?'Yes':'Partial')
   entry.putMetadataValue('P2.'+t+'.AppliedRegions',done.join(';'))
  }
  boolean any=keys.any{k->core.markerTargets().any{state[k]?[it]!=null}}
  boolean full=keys.every{k->core.TARGETS.every{state[k]?[it]!=null}}
  entry.putMetadataValue('P2.Applied',full?'Yes':any?'Partial':'No')
 }
 static void recordDAPI(core,entry,Map p,Map cfg,Collection configured,Collection keys){
  def state=components(core,entry,keys)
  configured.each{k->state[k]=[DAPI:[signature:signature(core,core.regionProfile(p,k),'DAPI',cfg),revision:p.revision,channelRevision:cfg.channelRevisions?.DAPI?:0,geometryRevision:cfg.geometryRevision?:0,detectionEpoch:cfg.detectionEpoch?:0]]}
  persist(core,entry,state,keys)
 }
 static void recordFull(core,entry,Map p,Map cfg,Collection keys){
  def state=[:]
  keys.each{k->
   def rp=core.regionProfile(p,k),dapiSig=signature(core,rp,'DAPI',cfg)
   state[k]=[DAPI:[signature:dapiSig,revision:p.revision,channelRevision:cfg.channelRevisions?.DAPI?:0,geometryRevision:cfg.geometryRevision?:0,detectionEpoch:cfg.detectionEpoch?:0]]
   core.markerTargets().each{t->state[k][t]=[signature:signature(core,rp,t,cfg),method:core.markerMode(rp,t),dapiSignature:dapiSig,revision:p.revision,channelRevision:cfg.channelRevisions?.get(t)?:0,geometryRevision:cfg.geometryRevision?:0,detectionEpoch:cfg.detectionEpoch?:0]}
  }
  persist(core,entry,state,keys)
 }
 static List stale(core,Map state,Map rp,Map cfg){
  core.TARGETS.findAll{t->
   def component=state[t]
   component!=null&&((((component.channelRevision?:0) as int)!=(((cfg.channelRevisions?:[:])[t]?:0) as int))||((component.geometryRevision?:0) as int)!=((cfg.geometryRevision?:0) as int)||((component.detectionEpoch?:0) as int)!=((cfg.detectionEpoch?:0) as int)||(component.signature!=null?component.signature!=signature(core,rp,t,cfg):(t!='DAPI'&&component.model!=cfg.models[t]?.sha256)))
  }
 }
 static Map changedRegions(core,Map working,Map saved,Map cfg,Collection keys){
  keys.collectEntries{k->
   def currentRegion=core.regionProfile(working,k),savedRegion=core.regionProfile(saved,k)
   def changed=core.TARGETS.findAll{t->signature(core,currentRegion,t,cfg)!=signature(core,savedRegion,t,cfg)}
   [(k):changed]
  }.findAll{k,roles->!roles.isEmpty()}
 }
 static Map staleRegions(core,entry,Map p,Map cfg,Collection present=null){
  def state=components(core,entry,present?:core.REGION_KEYS)
  (present?:state.keySet()).findAll{it in core.REGION_KEYS}.collectEntries{k->
   [(k):stale(core,state[k]?:[:],core.regionProfile(p,k),cfg)]
  }.findAll{k,roles->!roles.isEmpty()}
 }
 static List exportWarnings(core,project,Map cfg){
  project.getImageList().findAll{core.selected(cfg,it)&&hasSaved(it)}.collect{entry->
   [animal:core.animal(entry),image:entry.getImageName(),regions:staleRegions(core,entry,core.profile(cfg,entry),cfg)]
  }.findAll{!it.regions.isEmpty()}.sort{a,b->core.compareSubjects(a.animal,b.animal)}
 }
 static void verify(core,entry,data,List rows,Map cfg,Map p,String t,Collection keys){
  def owned=Collections.newSetFromMap(new IdentityHashMap());owned.addAll(data.getHierarchy().getCellObjects())
  if(rows.any{!owned.contains(it.cell)})throw new IllegalStateException('Some cells belong to another image. Reload before applying.')
  if(!(t in core.markerTargets()))throw new IllegalArgumentException('Choose one marker.')
  if(!core.selected(cfg,entry))throw new IllegalStateException('Use the selected analysis image for this animal.')
  def present=core.regions(data).collect{core.regionKey(it)}
  if(keys.isEmpty()||keys.any{!(it in present)})throw new IllegalStateException('Choose an existing region to apply.')
  core.normalizeProfile(p)
  core.requireMarkers(data,p,cfg.models,[t],keys)
  def target=rows.findAll{it.regionKey in keys},state=components(core,entry,present)
  // DAPI is frozen and checked below against its saved signature and states.
  // Missing measurements on already excluded objects must not block a marker.
  core.requireSignalMeasurements(target.findAll{it.dapi=='count'},p,[t])
  def prep=core.preparation(data,rows)
  keys.each{k->
   def rp=core.regionProfile(p,k),component=state[k]?.DAPI
   if(prep[k]?.status!='READY'||component==null)throw new IllegalStateException('Apply DAPI QC first in '+k+'.')
   if(component.signature!=null&&component.signature!=signature(core,rp,'DAPI',cfg))throw new IllegalStateException('DAPI settings changed in '+k+'. Apply DAPI QC first; then apply markers again.')
   if(target.findAll{it.regionKey==k}.any{it.cell.getMetadata().get('P2.dapi.state')!=it.dapi})throw new IllegalStateException('The DAPI result changed in '+k+'. Apply DAPI QC first.')
  }
 }
 static String savedClass(core,Map meta,String dapi){
  if(dapi=='count')return 'DAPI_QC_count'+core.markerTargets().findAll{meta.get('P2.'+it+'.state')=='positive'}.collect{': '+core.channel(it)}.join('')
  dapi=='ignore'?'DAPI_QC_ignore':dapi=='artifact'?'artifact_excluded':'DAPI_QC_review'
 }
 static String markerState(Map row,String target){
  row.dapi!='count'||row[target]==null?'unscored':row[target]?'positive':'negative'
 }
 static void correctCell(core,project,entry,data,Map row,Map models,String target,Boolean positive){
  def actual=project.getEntry(data),cell=row.cell
  if(actual==null||actual.getID().toString()!=entry.getID().toString()||
   !data.getHierarchy().getCellObjects().any{it.is(cell)})throw new IllegalStateException('Select a detected cell on the current analysis image.')
  def cfg=core.settings(project),p=core.profile(cfg,entry)
  if(!(target in core.TARGETS)||!core.selected(cfg,entry))throw new IllegalStateException('Open the selected analysis image for this animal.')
  if(target=='DAPI'&&positive==true)throw new IllegalArgumentException('Choose a marker to mark this cell positive.')
  def regions=core.regions(data).collect{core.regionKey(it)},region=row.regionKey
  def applied=components(core,entry,regions)[region]?:[:]
  if(!(region in regions)||applied.DAPI==null||applied[target]==null)throw new IllegalStateException('Apply '+core.label(target)+' in this region first.')
  def outdated=stale(core,applied,core.regionProfile(p,region),cfg)
  if(outdated.any{it in ['DAPI',target]})throw new IllegalStateException('Apply the saved DAPI and '+core.label(target)+' settings for this region first.')

  def meta=cell.getMetadata(),corrections=core.manualCalls(cell)
  String source=core.channel(target),dapi=meta.get('P2.dapi.state'),markerKey='P2.'+target+'.state'
  def changes=[(core.manualCallKey(target,false)):positive==false?source:null]
  if(target!='DAPI')changes[core.manualCallKey(target,true)]=positive==true?source:null
  if(positive!=null){
   if(corrections.get(target)==positive)throw new IllegalStateException('This cell already has that manual '+core.label(target)+' correction.')
   if(row.artifact||dapi!='count')throw new IllegalStateException('Select a DAPI nucleus currently included in the saved counts.')
   if(target=='DAPI'){
    changes['P2.dapi.base_state']=row.savedDAPI
    changes['P2.dapi.manual_override']=row.manualDAPI.toString()
    changes['P2.dapi.state']=dapi='ignore'
    changes['P2.dapi.reason']='manual_cell_exclusion'
   }else{
    String requested=positive?'positive':'negative'
    if(meta.get(markerKey)==requested)throw new IllegalStateException('This cell is already scored '+core.label(target)+'-'+requested+'.')
    if(!positive&&meta.get(markerKey)!='positive')throw new IllegalStateException('Select a cell currently scored '+core.label(target)+'-positive in the saved counts.')
    changes[markerKey]=requested
   }
  }else{
   if(!corrections.containsKey(target))throw new IllegalStateException('This cell has no manual '+core.label(target)+' correction to clear.')
   corrections.remove(target)
   def rescored=row+[values:new LinkedHashMap(row.values),manualCalls:corrections]
   core.score([rescored],p,models)
   if(target=='DAPI'){
    if(rescored.dapi=='unconfigured')throw new IllegalStateException('Apply DAPI QC before clearing this correction.')
    changes['P2.dapi.state']=dapi=rescored.dapi
    changes['P2.dapi.reason']=rescored.dapiReason
    changes['P2.dapi.failed_filters']=rescored.dapiFailures.join('; ')
    changes['P2.dapi.missing_filters']=rescored.dapiMissing.join('; ')
    core.markerTargets().findAll{applied[it]!=null&&!(it in outdated)}.each{t->changes['P2.'+t+'.state']=markerState(rescored,t)}
   }else{
    if(dapi=='count'&&rescored.dapi!='count')throw new IllegalStateException('Apply DAPI QC before clearing this correction.')
    changes[markerKey]=dapi=='count'?markerState(rescored,target):'unscored'
   }
  }

  def previous=changes.keySet().collectEntries{k->[(k):meta.get(k)]}
  previous['P2.last_assigned_class']=meta.get('P2.last_assigned_class')
  def previousClass=cell.getPathClass(),wasChanged=data.isChanged()
  try{
   changes.each{k,v->if(v==null)meta.remove(k);else meta.put(k,v)}
   String cls=savedClass(core,meta,dapi)
   cell.setPathClass(PathClass.fromString(cls));meta.put('P2.last_assigned_class',cls)
   data.getHierarchy().fireObjectClassificationsChangedEvent(core,[cell])
   data.setChanged(true)
   core.backupSave(project,entry,data)
  }catch(Exception ex){
   previous.each{k,v->if(v==null)meta.remove(k);else meta.put(k,v)}
   cell.setPathClass(previousClass)
   data.getHierarchy().fireObjectClassificationsChangedEvent(core,[cell])
   data.setChanged(wasChanged)
   throw ex
  }
 }
 static Map apply(core,project,entry,data,List rows,Map cfg,Map p,String t,Collection requested){
  def actual=project.getEntry(data)
  if(actual==null||actual.getID().toString()!=entry.getID().toString())throw new IllegalStateException('The target image does not match these image data. Reload before applying.')
  def keys=requested.collect{it.toString()}.unique()
  verify(core,entry,data,rows,cfg,p,t,keys)
  def present=core.regions(data).collect{core.regionKey(it)},state=components(core,entry,present)
  def target=rows.findAll{it.regionKey in keys},other=t=='cFos'?'mCherry':'cFos'
  target.each{r->
   def c=r.cell,meta=c.getMetadata()
   meta.put('P2.'+t+'.state',markerState(r,t))
   meta.put('P2.'+t+'.method',core.markerMode(core.regionProfile(p,r.regionKey),t))
   meta.put('P2.'+t+'.settings_revision',p.revision.toString())
   meta.put('P2.region',r.regionKey)
   // Compose from saved states only; the other marker's preview is never committed here.
   String cls=savedClass(core,meta,r.dapi)
   c.setPathClass(PathClass.fromString(cls));meta.put('P2.last_assigned_class',cls)
  }
  keys.each{k->
   def rp=core.regionProfile(p,k),ds=signature(core,rp,'DAPI',cfg)
   state[k]=state[k]?:[:]
   state[k].DAPI=[signature:ds,revision:state[k].DAPI?.revision?:p.revision,channelRevision:cfg.channelRevisions?.DAPI?:0,geometryRevision:cfg.geometryRevision?:0,detectionEpoch:cfg.detectionEpoch?:0]
   state[k][t]=[signature:signature(core,rp,t,cfg),method:core.markerMode(rp,t),dapiSignature:ds,revision:p.revision,channelRevision:cfg.channelRevisions?.get(t)?:0,geometryRevision:cfg.geometryRevision?:0,detectionEpoch:cfg.detectionEpoch?:0]
  }
  data.getHierarchy().fireObjectClassificationsChangedEvent(core,target*.cell)
  data.setChanged(true);core.backupSave(project,entry,data)
  persist(core,entry,state,present);project.syncChanges()
  [marker:core.label(t),regions:keys,positive:target.count{it.dapi=='count'&&it[t]==true},unscored:target.count{it.dapi=='count'&&it[t]==null},otherMarkerPreserved:true]
 }
}
return ICHNOSMarkerApplication
