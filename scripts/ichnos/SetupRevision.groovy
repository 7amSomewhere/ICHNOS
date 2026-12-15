/** Keeps channel/region identities stable while setup choices change. Never edits image objects. */
class ICHNOSSetupRevision {
 static String fingerprint(api,Object value){qupath.lib.io.GsonTools.getInstance().toJson(api.canonical(value))}
 static Map binding(Map cfg,String id){id=='DAPI' ? [source:cfg.channels.nuclear,compartment:'nucleus'] : cfg.channelCatalog[id]}
 static Map revise(api,Map old,Map cfg){
  def oldIds=old.channels.markerIds,newIds=cfg.channels.markerIds
  def changed=newIds.findAll{old.channelCatalog[it]!=null&&fingerprint(api,binding(old,it))!=fingerprint(api,binding(cfg,it))}
  def removed=oldIds-newIds,added=newIds-oldIds
  boolean nuclear=old.channels.nuclear!=cfg.channels.nuclear
  boolean regions=fingerprint(api,old.regions)!=fingerprint(api,cfg.regions)||old.overlapPolicy!=cfg.overlapPolicy
  boolean detector=fingerprint(api,old.detector)!=fingerprint(api,cfg.detector)
  boolean channelChange=fingerprint(api,old.channels)!=fingerprint(api,cfg.channels)
  cfg.channelCatalog=new LinkedHashMap(old.channelCatalog)+cfg.channelCatalog
  cfg.regionCatalog=new LinkedHashMap(old.regionCatalog)+cfg.regionCatalog
  cfg.channelRevisions=new LinkedHashMap(old.channelRevisions?:[:])+(cfg.channelRevisions?:[:])
  cfg.detectionRevisions=new LinkedHashMap(old.detectionRevisions?:[:])+(cfg.detectionRevisions?:[:])
  cfg.freshNucleiRequired=new LinkedHashMap(old.freshNucleiRequired?:[:])+(cfg.freshNucleiRequired?:[:])
  cfg.suspendedModels=cfg.suspendedModels?:[:]
  boolean needsDetection=false
  changed.each{id->
   cfg.channelRevisions[id]=((old.channelRevisions[id]?:0) as int)+1
   def previous=cfg.models.remove(id)
   if(previous!=null){cfg.suspendedModels[id]=cfg.suspendedModels[id]?:[];cfg.suspendedModels[id]<<[binding:binding(old,id),revision:old.channelRevisions[id]?:0,model:previous]}
   def reusable=cfg.suspendedModels[id]?.reverse()?.find{fingerprint(api,it.binding)==fingerprint(api,binding(cfg,id))}
   if(reusable!=null)cfg.models[id]=reusable.model
  }
  if(nuclear){
   cfg.channelRevisions.DAPI=((old.channelRevisions.DAPI?:0) as int)+1
   boolean newModel=cfg.models.DAPI!=null&&cfg.models.DAPI.sha256!=old.models.DAPI?.sha256
   if(cfg.models.DAPI!=null&&!newModel){cfg.suspendedModels.DAPI=cfg.suspendedModels.DAPI?:[];cfg.suspendedModels.DAPI<<[binding:binding(old,'DAPI'),model:cfg.models.remove('DAPI')]}
   cfg.previousDapiClassifier=old.dapiClassifier
   if(!newModel)cfg.dapiClassifier=[configured:true,mode:'none',intent:'none',revision:((old.dapiClassifier.revision?:0) as int)+1]
  }
  cfg.regions.each{r->
   def before=old.regionCatalog[r.key]
   boolean rebound=before==null||before.annotation!=r.annotation||before.matchBy!=r.matchBy
   if(nuclear||detector||rebound){
    needsDetection=true
    cfg.detectionRevisions[r.key]=((old.detectionRevisions[r.key]?:0) as int)+1
    if(nuclear||rebound)cfg.freshNucleiRequired[r.key]=cfg.detectionRevisions[r.key]
   }
  }
  if(needsDetection){
   cfg.detectionEpoch=((old.detectionEpoch?:0) as int)+1
   cfg.compatibility.legacyPreparation=false
   if(cfg.dapiClassifier.mode=='saved'){
    cfg.previousDapiClassifier=old.dapiClassifier
    cfg.dapiClassifier=[configured:true,mode:'none',intent:'none',revision:((old.dapiClassifier.revision?:0) as int)+1]
   }
  }
  if(regions){cfg.geometryRevision=((old.geometryRevision?:0) as int)+1;if(old.requiredRegionGroups)cfg.requiredRegionGroups=cfg.regions*.group.unique()}
  if(channelChange||regions||detector){
   cfg.setupRevision=((old.setupRevision?:0) as int)+1
   cfg.lastSetupChange=[revision:cfg.setupRevision,kept:newIds.findAll{it in oldIds&&!(it in changed)},added:added,removed:removed,changed:changed,nuclearChanged:nuclear,regionsChanged:regions,detectorChanged:detector,settingsPreserved:true]
   // Keep the established workbook untouched when its fixed marker/region layout no longer fits.
   if(channelChange||regions)cfg.compatibility.legacyExport=false
  }
  cfg
 }
}
return ICHNOSSetupRevision
