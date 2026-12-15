

import java.nio.file.*

import java.nio.FloatBuffer

import java.nio.IntBuffer

import java.security.MessageDigest

import java.util.Locale

import org.bytedeco.opencv.opencv_core.Mat

import org.bytedeco.opencv.opencv_ml.RTrees

import org.bytedeco.opencv.global.opencv_core

import qupath.lib.io.GsonTools

import qupath.lib.io.PathIO

import qupath.lib.objects.PathObjectFilter

import qupath.lib.objects.classes.PathClass

import qupath.lib.objects.classes.PathClassTools

import qupath.lib.classifiers.object.ObjectClassifiers

import qupath.lib.plugins.parameters.ParameterList

import qupath.opencv.ml.OpenCVClassifiers

import qupath.opencv.ml.objects.OpenCVMLClassifier

import qupath.opencv.ml.objects.features.FeatureExtractors



class ICHNOSAnalysisCore {

 List REGION_KEYS = []

 List TARGETS=['DAPI','cFos','mCherry']

 Map FEATURES=[

 DAPI:['Detection probability','Nucleus: Area µm^2','Nucleus: Circularity','Nucleus: Solidity','Custom: DAPI brightness vs median nucleus','Custom: DAPI contrast','Custom: DAPI edge drop','Nucleus: DAPI: Mean','Nucleus: DAPI: Median','Nucleus: DAPI: Std.Dev.'],

 cFos:['Nucleus: cFos: Mean','Nucleus: cFos: Median','Custom: cFos local background','Custom: cFos median - background'],

 mCherry:['Cell: mCherry: Mean','Cell: mCherry: Median','Cytoplasm: mCherry: Mean','Cytoplasm: mCherry: Median','Custom: mCherry soma median','Custom: mCherry local background','Custom: mCherry median - background']]



 Map config=[channels:[nuclear:'DAPI',markers:markerTargets(),anatomicalGuide:'Parvalbumin'],compatibility:[legacyPreparation:true,legacyExport:true],storageFolder:'ichnos',regions:[]]

 def configApi
 def markerApi

 ClassLoader getClassLoader(){getClass().getClassLoader()}

 List markerTargets(){TARGETS.findAll{it!='DAPI'}}
 List knownTargets(){(['DAPI']+(config.channelCatalog?:[:]).keySet().toList()+markerTargets()).unique()}
 List primaryPair(){markerTargets().take(2)}
 boolean pairPositive(Map r){primaryPair().size()==2&&primaryPair().every{r[it]==true}}
 boolean pairUnscored(Map r){primaryPair().size()<2||primaryPair().any{r[it]==null}}
 int detectionRevision(String key){((config.detectionRevisions?:[:])[key]?:0) as int}
 boolean freshNucleiNeeded(String key){((config.freshNucleiRequired?:[:])[key]?:0) as int > 0}
 String regionLabel(String key){regionDefinitions().find{it.key==key}?.annotation?:key}
 List analysisTabs(){return TARGETS+(markerTargets().size()>=2 ? ['Double'] : [])}
 String markerCompartment(String role){int i=markerTargets().indexOf(role);i<0?'nucleus':(config.channels.markerCompartments?:[]).size()>i?config.channels.markerCompartments[i]:i==0?'nucleus':'cell'}
 int markerColour(String role){def colours=[0xff00ff,0x00ff00,0xff9933,0x55dddd,0xaa88ff,0xffffff];int i=role=='cFos'?0:role=='mCherry'?1:role==~ /Marker[0-9]+/?Integer.parseInt(role.substring(6))-1:markerTargets().indexOf(role);colours[Math.max(0,i)%colours.size()]}
 String channel(String role){
  if(role=='DAPI')return config.channels.nuclear as String
  if(role=='Parvalbumin')return config.channels.anatomicalGuide?:''
  int i=markerTargets().indexOf(role)
  i>=0?config.channels.markers[i] as String:role
 }
 String label(String role){role=='Double'?markerTargets().take(2).collect{channel(it)}.join('/'):channel(role)}
 String tabLabel(String role){role=='DAPI'?'Nuclear counterstain':role=='Double'?label(role):'Channel '+(markerTargets().indexOf(role)+2)+' - '+channel(role)}
 String rolePattern(){TARGETS.collect{java.util.regex.Pattern.quote(it)}.join('|')}
 String replaceRoles(Object value){value==null?'':value.toString().replaceAll('\\b('+rolePattern()+')\\b'){all,role->channel(role)}}

 String modelState(Map cfg,String target){
  if(target=='DAPI'&&cfg.dapiClassifier?.configured==true){
   if(cfg.dapiClassifier.mode=='none')return 'classifier off; included nucleus cutoffs decide'
   if(cfg.dapiClassifier.awaitingTraining==true)return 'awaiting your training labels and model'
  }
  def info=cfg.models[target]
  if(info==null)return target=='DAPI'?(cfg.compatibility.legacyPreparation==true?'Ichnos base classifier':'no quality classifier; included nucleus cutoffs decide'):'not trained'
  info.nuclei==null?'imported classifier; training details unavailable':info.nuclei+' training rows / '+(info.sampleCount ?: (info.animals?:[]).size())+' animals'
 }


 String text(Object value){replaceRoles(value)}
 String measurement(String key){replaceRoles(key)}

 void configure(Map cfg){

  config=cfg;REGION_KEYS=cfg.regions*.key
  TARGETS=['DAPI']+(cfg.channels.markerIds?:cfg.channels.markers.withIndex().collect{name,i->i==0?'cFos':i==1?'mCherry':'Marker'+(i+1)})

  FEATURES=[

   DAPI:['Detection probability','Nucleus: Area µm^2','Nucleus: Circularity','Nucleus: Solidity','Custom: DAPI brightness vs median nucleus','Custom: DAPI contrast','Custom: DAPI edge drop','Nucleus: DAPI: Mean','Nucleus: DAPI: Median','Nucleus: DAPI: Std.Dev.'],

   cFos:['Nucleus: cFos: Mean','Nucleus: cFos: Median','Custom: cFos local background','Custom: cFos median - background'],

   mCherry:['Cell: mCherry: Mean','Cell: mCherry: Median','Cytoplasm: mCherry: Mean','Cytoplasm: mCherry: Median','Custom: mCherry soma median','Custom: mCherry local background','Custom: mCherry median - background']

  ]
  markerTargets().each{t->FEATURES[t]=markerCompartment(t)=='nucleus' ? ['Nucleus: '+t+': Mean','Nucleus: '+t+': Median','Custom: '+t+' local background','Custom: '+t+' median - background']:['Cell: '+t+': Mean','Cell: '+t+': Median','Cytoplasm: '+t+': Mean','Cytoplasm: '+t+': Median','Custom: '+t+' soma median','Custom: '+t+' local background','Custom: '+t+' median - background']}
  FEATURES=FEATURES.findAll{role,keys->role in TARGETS}.collectEntries{role,keys->[(role):keys.collect{measurement(it)}]}

 }

 Path statePath(project,String relative){

  project.getPath().getParent().resolve((config.storageFolder?:'ichnos')+'/'+relative)

 }

 List regionDefinitions(){

  config.regions

 }

 String regionKey(ann){

  def hit=regionDefinitions().findAll{r->r.annotation==(r.matchBy=='name'?ann.getName():ann.getPathClass()?.toString())}

  if(hit.size()>1)throw new IllegalStateException('One annotation matches multiple configured regions.')

  hit?hit[0].key:null

 }

 boolean requiredRegionsPresent(data){

  def groups=regions(data).collect{a->regionDefinitions().find{it.key==regionKey(a)}.group}

  groups.containsAll(config.requiredRegionGroups?:[])

 }

 int compareSubjects(a,b){

  def aa=a?.toString()?:'',bb=b?.toString()?:''

  aa==~ /\d+/ && bb==~ /\d+/ ? new BigInteger(aa)<=>new BigInteger(bb):aa.compareToIgnoreCase(bb)

 }





 List parameterModes(){

  def out=[[name:'Combined DAPI / cFos / mCherry result',id:'combined',key:'combined',kind:'combined']]

  def shape=[['Nucleus area minimum','Nucleus: Area µm^2','min','Minimum nucleus area'],['Nucleus area maximum','Nucleus: Area µm^2','max','Maximum nucleus area'],['Circularity minimum','Nucleus: Circularity','min','Minimum nuclear circularity'],['Solidity minimum','Nucleus: Solidity','min','Minimum nuclear solidity']]

  TARGETS.each{t->

   out<<[name:t+' combined result',id:t+'_combined',key:'combined',kind:'combined',target:t,section:'shared',order:0,commonLabel:'Combined result']

   out<<(t=='DAPI' ? [name:'DAPI QC: classifier count-vote minimum',id:'DAPI_vote_min',key:'DAPI_count_vote',target:t,direction:'min',bounded:true,section:'shared',order:1,commonLabel:'Classifier agreement minimum'] : [name:t+' classifier positive-vote cutoff',id:t+'_vote',key:t+'_vote',target:t,kind:'vote',bounded:true,section:'shared',order:1,commonLabel:'Classifier agreement minimum'])

   shape.eachWithIndex{a,i->

    out<<[name:t+(t=='DAPI'?' QC: ':' QC review: ')+a[0],id:'DAPI_'+i,key:a[1],target:t,direction:a[2],reviewOnly:false,ruleTarget:'DAPI',readOnly:t!='DAPI',section:'shared',order:2+i,commonLabel:a[3],geometryIndex:i]

   }

   ['Nucleus','Cytoplasm','Cell'].eachWithIndex{part,pi->

    ['Mean','Median'].eachWithIndex{stat,si->

     out<<[name:t+': '+part.toLowerCase()+' '+stat.toLowerCase(),id:t+'_'+part+'_'+stat,key:part+': '+t+': '+stat,target:t,direction:'min',section:'shared',order:6+pi*2+si,commonLabel:[Nucleus:'Nucleus',Cytoplasm:'Cytoplasm',Cell:'Whole-cell'][part]+' '+stat.toLowerCase()+' intensity']

    }

   }

   out<<(t=='DAPI' ? [name:'DAPI QC: DAPI edge drop minimum',id:'DAPI_5',key:'Custom: DAPI edge drop',target:t,direction:'min',section:'shared',order:12,commonLabel:'Boundary edge-drop minimum'] : [name:t+' QC review: low edge drop',id:t+'_edge_review',key:'Custom: '+t+' edge drop',target:t,direction:'min',reviewOnly:false,signed:true,section:'shared',order:12,commonLabel:'Boundary edge-drop minimum'])

   if(t=='DAPI')out<<[name:'DAPI QC: DAPI contrast minimum',id:'DAPI_4',key:'Custom: DAPI contrast',target:t,direction:'min',section:'shared',order:13,commonLabel:'Contrast minimum',contrast:true]

   if(t=='DAPI'){
    out<<[name:'DAPI: median minus local background',id:'DAPI_bg',key:'Custom: DAPI median - background',target:t,direction:'min',signed:true,section:'shared',order:14,commonLabel:'Median minus local background']
    out<<[name:'DAPI: signal elongation maximum',id:'DAPI_signal_elongation',key:'Custom: DAPI elongation',target:t,direction:'max',initial:3d,section:'shared',order:15,commonLabel:'Maximum signal elongation',signalElongation:true]
   }
   else{
    out<<[name:t+': contrast minimum',id:t+'_contrast',key:'Custom: '+t+' contrast',target:t,direction:'min',section:'shared',order:13,commonLabel:'Contrast minimum',contrast:true]


    out<<[name:t+': median minus local background',id:t+'_bg',key:'Custom: '+t+' median - background',target:t,direction:'min',signed:true,section:'shared',order:14,commonLabel:'Median minus local background']

    out<<[name:t+' QC review: high elongation',id:t+'_shape_review',key:'Custom: '+t+' elongation',target:t,direction:'max',reviewOnly:false,initial:3d,section:'shared',order:15,commonLabel:'Maximum signal elongation',signalElongation:true]

   }

  }

  if(markerTargets().size()>=2)out<<[name:'Double combined result',id:'Double_combined',key:'combined',kind:'combined',target:'Double',section:'shared',order:0]

  out

 }



 String stamp(){new java.text.SimpleDateFormat('yyyyMMdd-HHmmss-SSS').format(new Date())}

 String animal(entry){if(config.compatibility.legacyExport==true){def legacy=entry.getImageName()=~/^#(\d+)(?:\.\d+)?-/;if(legacy.find())return legacy.group(1)};def explicit=entry.getMetadataValue('AnimalID')?:entry.getMetadataValue('SubjectID');if(explicit)return explicit;def m=entry.getImageName()=~/^#(\d+)(?:\.\d+)?-/;m.find()?m.group(1):entry.getImageName()}

 Map read(Path p){GsonTools.getInstance().fromJson(Files.readString(p),Map)}

 void json(Path p,Object value){Files.createDirectories(p.getParent());def temp=Files.createTempFile(p.getParent(),'writing_','.json');try{Files.writeString(temp,GsonTools.getInstance(true).toJson(value));Files.move(temp,p,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)}finally{Files.deleteIfExists(temp)}}

 String hash(Path p){MessageDigest.getInstance('SHA-256').digest(Files.readAllBytes(p)).encodeHex().toString()}



 Map settings(project){

  def file=project.getPath().getParent().resolve('scripts/ichnos/ProjectConfig.groovy')

  if(configApi==null)configApi=new GroovyShell(getClassLoader()).evaluate(file.toFile())

  def cfg=configApi.load(project);configure(cfg);cfg

 }

 List regions(data){

  def found=data.getHierarchy().getAnnotationObjects().findAll{it.getROI()?.isArea()&&regionKey(it)!=null}

  if(found.isEmpty())throw new IllegalStateException('No configured analysis region was found. Check Project setup and annotation names/classes.')

  if(found.groupBy{regionKey(it)}.any{k,v->v.size()>1})throw new IllegalStateException('Use at most one annotation for each configured region.')

  if(found.collect{it.getROI().getImagePlane()}.unique().size()!=1)throw new IllegalStateException('All analysis regions must use one image plane.')

  found.groupBy{a->regionDefinitions().find{it.key==regionKey(a)}.group}.each{group,items->

   if(items.size()>1){for(int i=0;i<items.size();i++)for(int j=i+1;j<items.size();j++)if(items[i].getROI().getGeometry().intersection(items[j].getROI().getGeometry()).getArea()>1e-6)throw new IllegalStateException(group+' side outlines overlap; correct their boundaries.')}

  }

  found.sort{REGION_KEYS.indexOf(regionKey(it))}

 }

 List masks(data){

  def prior=null

  regions(data).collect{ann->

   String key=regionKey(ann);def definition=regionDefinitions().find{it.key==key}

   def original=ann.getROI().getGeometry(),overlap=prior==null?0d:original.intersection(prior).getArea()

   if(overlap>1e-6&&config.overlapPolicy=='reject')throw new IllegalStateException('Analysis regions overlap. Correct the outlines or choose ordered priority in Project setup.')

   def g=prior==null?original:original.difference(prior)

   if(g.isEmpty()||g.getArea()<=0)throw new IllegalStateException(key+' has no area after overlap handling.')

   prior=prior==null?original:prior.union(original)

   [annotation:ann,key:key,brainRegion:definition.group,side:definition.side,geometry:g,overlapRemoved:original.getArea()-g.getArea()]

  }

 }



 Map regionProfile(Map p,String key){

  if(!(key in REGION_KEYS))throw new IllegalArgumentException('Unknown region '+key)

  p.regions=p.regions?:[:]

  if(p.regions[key]==null){

   def one=new LinkedHashMap(p);one.remove('regions')

   one.filters=readCopy(p.filters?:[:]);one.markerModes=readCopy(p.markerModes?:[:]);p.regions[key]=one

  }

  p.regions[key]

 }

 Map readCopy(Map v){GsonTools.getInstance().fromJson(GsonTools.getInstance().toJson(v),Map)}



 void validateProfile(Map p){

  markerTargets().collect{it+'Cutoff'}.each{k->if(p[k]==null||!Double.isFinite(p[k] as double)||(p[k] as double)<0||(p[k] as double)>1)throw new IllegalStateException('Marker vote cutoffs must be finite and between 0 and 1.')}

  if(p.dapiSource!='filters'||!(p.dapiVoteSource in ['saved','trained']))throw new IllegalStateException('DAPI decisions must use enabled filters and a valid vote measurement source.')

  p.filters.each{k,r->if(r.cutoff==null||!Double.isFinite(r.cutoff as double)||!(r.direction in ['min','max'])||!(r.target in knownTargets()))throw new IllegalStateException('Invalid saved filter: '+k)}

 }

 Map normalizeProfile(Map p){

  p.regions=p.regions?:[:];p.filters=p.filters?:[:]

  def migrate = { Map regionProfile ->
   regionProfile.dapiVoteSource = regionProfile.dapiVoteSource ?:
    (regionProfile.dapiSource == 'trained_classifier' ? 'trained' : 'saved')
   regionProfile.dapiSource = 'filters'
   regionProfile.filters = regionProfile.filters ?: [:]
   regionProfile.markerModes = regionProfile.markerModes ?: [:]
   markerTargets().each { target ->
    String cutoffKey = target + 'Cutoff'
    regionProfile[cutoffKey] = regionProfile[cutoffKey] == null ? 0.5d : regionProfile[cutoffKey]
    def scoringMode = regionProfile.markerModes[target] ?: 'classifier'
    if (!(scoringMode in ['classifier', 'cutoffs'])) {
     throw new IllegalStateException('Unknown marker scoring method.')
    }
    regionProfile.markerModes[target] = scoringMode
   }
   regionProfile.filters.values().each { it.reviewOnly = false }
  }

  migrate(p)

  REGION_KEYS.each{key->def rp=regionProfile(p,key);migrate(rp);validateProfile(rp)}

  p.revision=(p.revision?:0) as int

  applyDAPIClassifierPolicy(p)
  validateProfile(p);p

 }

 Map profile(cfg,entry){

  def p=[revision:0,cFosCutoff:0.5d,mCherryCutoff:0.5d,dapiSource:'filters',dapiVoteSource:null,filters:[:],regions:[:]]

  if(cfg.images[entry.getID()]!=null)p.putAll(readCopy(cfg.images[entry.getID()]))

  if(config.compatibility.legacyPreparation!=true&&cfg.images[entry.getID()]==null){

   p.filters.DAPI_0=[measurement:'Nucleus: Area µm^2',target:'DAPI',direction:'min',cutoff:0d,active:true,reviewOnly:false]

  }

  normalizeProfile(p)

 }

 Object canonicalProfile(Object v){

  if(v instanceof Map){def m=new TreeMap();v.each{k,x->if(!(k in ['revision','image','animal','dapiLow','dapiHigh']))m[k]=canonicalProfile(x)};return m}

  if(v instanceof Collection)return v.collect{canonicalProfile(it)}

  if(v instanceof Number)return v.doubleValue()

  v

 }

 String profileSignature(Map p){GsonTools.getInstance().toJson(canonicalProfile(p))}

 boolean legacyMarkerGeometry(String key,Map rule){rule.target in markerTargets()&&key==~/(cFos|mCherry)_geometry_[0-3]_review/}
 Map dapiFilters(Map rp){rp.filters.findAll{k,r->r.target=='DAPI'&&r.active==true&&r.reviewOnly!=true}}

 boolean validMeasurement(v){v!=null&&Double.isFinite(v as double)&&(v as double)!=-99999d}


 String markerMode(Map rp,String t){(rp.markerModes?:[:])[t]?:'classifier'}
 void useClassifier(Map rp,String t,boolean use){rp.markerModes=rp.markerModes?:[:];rp.markerModes[t]=use?'classifier':'cutoffs'}
 List disableUnavailableMarkerClassifiers(Map p,Map models,Collection keys){
  def changed=[]
  keys.each{key->
   def rp=regionProfile(p,key)
   markerTargets().each{t->
    if(models[t]==null&&markerMode(rp,t)=='classifier'){
     useClassifier(rp,t,false);changed<<[region:key,marker:t]
    }
   }
  }
  changed
 }
 Map markerFilters(Map rp,String t){rp.filters.findAll{k,r->r.target==t&&r.active==true&&!legacyMarkerGeometry(k,r)}}
 boolean fluorescenceRule(Map r){def key=r.measurement?:'';r.target in markerTargets()&&(key==~ /^(Nucleus|Cytoplasm|Cell): .+: (Mean|Median)$/ || key==~ /Custom: .+ (contrast|median - background|soma median)/)}
 boolean markerConfigured(Map rp,String t,Map models){markerMode(rp,t)=='classifier'?models[t]!=null:markerFilters(rp,t).any{k,r->fluorescenceRule(r)}}
 Map markerReadiness(data,Map p,Map models){markerTargets().collectEntries{t->[(t):regions(data).collect{regionKey(it)}.findAll{markerConfigured(regionProfile(p,it),t,models)}]}}
 List unmeasuredSignalFilters(List rows,Map p,Collection roles=TARGETS){
  // A missing measurement cannot matter after another enabled DAPI rule has
  // already excluded that object. Markers only score accepted DAPI cells.
  def geometry=['Nucleus: Area µm^2','Nucleus: Circularity','Nucleus: Solidity'] as Set
  rows.collectMany{row->
   def rp=regionProfile(p,row.regionKey),dapiRules=dapiFilters(rp)
   def checks=dapiRules.collectEntries{k,r->[(k):testRule(row,k,r)]}
   def corrections=row.manualCalls?:[:]
   boolean manual=row.manualDAPI==true,excluded=corrections.DAPI==false,artifact=row.artifact==true
   boolean definiteFailure=checks.any{k,result->result.state=='fail'}
   boolean accepted=!artifact&&!excluded&&(manual?row.savedDAPI=='count':!dapiRules.isEmpty()&&checks.every{k,result->result.passes})
   rp.filters.findAll{k,r->
    if(r.active!=true||!(r.target in roles)||legacyMarkerGeometry(k,r)||r.measurement=='DAPI_count_vote'||row.values.containsKey(r.measurement))return false
    if(r.target=='DAPI')return !artifact&&!excluded&&!manual&&!definiteFailure&&!(r.measurement in geometry)
    accepted&&!corrections.containsKey(r.target)
   }.collect{k,r->row.regionKey+': '+r.measurement}
  }.unique()
 }
 void requireSignalMeasurements(List rows,Map p,Collection roles=TARGETS){
  def missing=unmeasuredSignalFilters(rows,p,roles)
  if(missing)throw new IllegalStateException('Click Update measurements before applying these included cutoffs: '+missing.join('; '))
 }
 void requireMarkers(data,Map p,Map models,Collection roles=null,Collection keys=null){
  def present=keys?:regions(data).collect{regionKey(it)}
  def pending=[]
  present.each{key->(roles?:markerTargets()).each{t->def rp=regionProfile(p,key);if(!markerConfigured(rp,t,models))pending<<key+' / '+label(t)+': '+(markerMode(rp,t)=='classifier'?'train a classifier or untick Use classifier':'include at least one intensity, contrast or background-difference cutoff')}}
  if(pending)throw new IllegalStateException(pending.join('; '))
 }
 def markerApplications(project){if(markerApi==null)markerApi=new GroovyShell(getClassLoader()).evaluate(project.getPath().getParent().resolve('scripts/ichnos/MarkerApplication.groovy').toFile());markerApi}
 Map applyMarker(project,entry,data,List rows,Map cfg,Map p,String t,Collection keys){markerApplications(project).apply(this,project,entry,data,rows,cfg,p,t,keys)}
 Map testRule(Map row,String key,Map rule){

  def raw=row.values[rule.measurement?:key]

  if(!validMeasurement(raw))return [state:'missing',passes:false,value:raw]

  boolean pass=rule.direction=='max'?(raw as double)<=(rule.cutoff as double):(raw as double)>=(rule.cutoff as double)

  [state:pass?'pass':'fail',passes:pass,value:raw]

 }





 Map copyDAPIToRegions(Map p,String sourceKey,Collection targetKeys){

  normalizeProfile(p)

  if(!(sourceKey in REGION_KEYS))throw new IllegalArgumentException('Choose a valid source region.')

  def source=regionProfile(p,sourceKey),enabled=dapiFilters(source)

  if(enabled.isEmpty())throw new IllegalStateException('Choose a source region with enabled DAPI QC cutoffs first.')

  def targets=targetKeys.collect{it.toString()}.unique().findAll{it!=sourceKey}

  if(targets.any{!(it in REGION_KEYS)})throw new IllegalArgumentException('Unknown target region.')

  def sourceFilters=source.filters.findAll{k,rule->rule.target=='DAPI'}

  targets.each{key->

   def target=regionProfile(p,key)

   def markerFilters=target.filters.findAll{k,rule->rule.target!='DAPI'}

   target.filters=new LinkedHashMap(markerFilters)

   target.filters.putAll(readCopy(sourceFilters))

   target.dapiSource='filters';target.dapiVoteSource=source.dapiVoteSource

   validateProfile(target)

  }

  [source:sourceKey,targets:targets,copiedCutoffs:sourceFilters.size(),enabledCutoffs:enabled.size(),scope:'CURRENT_IMAGE_DAPI_ONLY',independentCopies:true]

 }





 Map copyMarkerToRegions(Map p,String marker,String sourceKey,Collection destinations){

  if(!(marker in markerTargets()))throw new IllegalArgumentException('Choose cFos or mCherry.')

  normalizeProfile(p)

  if(!(sourceKey in REGION_KEYS))throw new IllegalArgumentException('Unknown source region.')

  def keys=destinations.collect{it.toString()}.unique().findAll{it!=sourceKey}

  if(keys.any{!(it in REGION_KEYS)})throw new IllegalArgumentException('Unknown destination region.')

  def source=regionProfile(p,sourceKey),rules=source.filters.findAll{k,r->r.target==marker&&!legacyMarkerGeometry(k,r)}

  keys.each{key->

   def target=regionProfile(p,key)

   target.filters=new LinkedHashMap(target.filters.findAll{k,r->r.target!=marker})

   target.filters.putAll(readCopy(rules));target[marker+'Cutoff']=source[marker+'Cutoff'];useClassifier(target,marker,markerMode(source,marker)=='classifier');validateProfile(target)

  }

  [source:sourceKey,targets:keys,channel:marker,independentCopies:true]

 }



 boolean selected(Map cfg,entry){cfg.selectedImages[animal(entry)]?.toString()==entry.getID()}

 void selectImage(project,entry){

  def cfg=settings(project),id=animal(entry)

  if(id==null)throw new IllegalStateException('Cannot identify this animal from the image name.')

  def path=statePath(project,'settings.json')

  def backup=path.getParent().resolve('backups/settings_'+stamp()+'.json');Files.createDirectories(backup.getParent());Files.copy(path,backup)

  cfg.selectedImages[id]=entry.getID();json(path,cfg)

 }

 boolean preparedCell(cell){

  def names=parts(cell)

  names.any{it in ['DAPI_QC_count','DAPI_QC_ignore','DAPI_QC_review','artifact_excluded']}||cell.getMetadata().containsKey('P2.dapi.base_state')

 }

 Map preparation(data,List rows){

  masks(data).collectEntries{m->

   def subset=rows.findAll{it.regionKey==m.key}

   boolean known=!subset.isEmpty()&&subset.every{preparedCell(it.cell)}

   boolean features=subset.findAll{!it.artifact}.every{r->validMeasurement(r.values['Nucleus: Area µm^2'])}

   String status=subset.isEmpty()?(m.annotation.getMetadata().get('P2.DAPI.prepared')=='Yes'?'READY':'NEEDS_DAPI'):!known?'LEGACY_DETECTIONS_NEED_PREPARATION':!features?'MISSING_MEASUREMENTS':'READY'

   if(detectionRevision(m.key)>0&&(subset.any{((it.cell.metadata.get('ICHNOS.detectionRevision')?:'0') as int)!=detectionRevision(m.key)}||(subset.isEmpty()&&((m.annotation.metadata.get('ICHNOS.detectionRevision')?:'0') as int)!=detectionRevision(m.key))))status='NEEDS_DAPI_REFRESH'
   [(m.key):[status:status,candidates:subset.size(),annotation:m.annotation]]

  }

 }



 double value(cell,String key){def v=cell.getMeasurements().get(key);v==null?Double.NaN:(v as double)}

 List parts(cell){def pc=cell.getPathClass();pc==null ? [] : PathClassTools.splitNames(pc).collect{it.toString()}}

 String savedDAPI(cell){

  def meta=cell.getMetadata()

  if(meta.get('P2.dapi.base_state')!=null&&meta.get('P2.last_assigned_class')==cell.getPathClass()?.toString())return meta.get('P2.dapi.base_state')

  def p=parts(cell)

  if(p.contains('DAPI_QC_count'))return 'count'

  if(p.contains('DAPI_QC_ignore'))return 'ignore'

  if(p.contains('DAPI_QC_review'))return 'review'

  if(p.contains('artifact_excluded'))return 'artifact'

  def old=cell.getMetadata().get('P2.dapi.state')

  old in ['count','ignore','review','artifact']?old:'review'

 }

 boolean manualDAPI(cell){

  def a=cell.getMetadata().get('DAPI.qc.automatic_state'),current=savedDAPI(cell)

  def meta=cell.getMetadata()

  if(meta.get('P2.last_assigned_class')!=null&&meta.get('P2.last_assigned_class')!=cell.getPathClass()?.toString())return true

  if(meta.containsKey('P2.dapi.manual_override'))return meta.get('P2.dapi.manual_override')=='true'

  a!=null&&current in ['count','ignore','review']&&a!=current

 }

 String manualCallKey(String target,boolean positive){
  (positive?'P2.manual_positive.':'P2.manual_exclude.')+target
 }

 Map manualCalls(cell){
  def result=[:],meta=cell.getMetadata()
  TARGETS.each{t->
   String source=channel(t)
   if(meta.get(manualCallKey(t,false))==source)result[t]=false
   else if(t!='DAPI'&&meta.get(manualCallKey(t,true))==source)result[t]=true
  }
  result
 }

 List rows(data){

  def names=data.getServer().getMetadata().getChannels()*.getName()

  if(!names.containsAll(TARGETS.collect{channel(it)}))throw new IllegalStateException('Missing configured channels: '+(TARGETS.collect{channel(it)}-names)+'; available: '+names)

  def cal=data.getServer().getPixelCalibration()

  if(!cal.hasPixelSizeMicrons()||cal.getPixelWidthMicrons()<=0||cal.getPixelHeightMicrons()<=0)throw new IllegalStateException('Micrometre pixel calibration is required.')

  def anns=regions(data),areas=masks(data)

  def artifacts=data.getHierarchy().getAnnotationObjects().findAll{a->def text=((a.getName()?:'')+' '+(a.getPathClass()?:'')).toLowerCase(Locale.ROOT);a.getROI()?.isArea()&&a.getROI().getImagePlane()==anns[0].getROI().getImagePlane()&&(text.contains('artifact')||text.contains('exclude'))}

  def art=artifacts.isEmpty()?null:artifacts.collect{it.getROI().getGeometry()}.inject{a,b->a.union(b)}

  def out=[]

  data.getHierarchy().getCellObjects().each{c->

   def n=c.getNucleusROI()

   if(n==null||n.getImagePlane()!=anns[0].getROI().getImagePlane())return

   def point=n.getGeometry().getFactory().createPoint(new org.locationtech.jts.geom.Coordinate(n.getCentroidX(),n.getCentroidY()))

   def hit=areas.find{it.geometry.covers(point)}

   if(hit==null)return

   boolean artifact=art!=null&&(art.covers(point)||n.getGeometry().intersection(art).getArea()/Math.max(1d,n.getArea())>=0.1d)

   def values=new LinkedHashMap(c.getMeasurements())

   // Private stable role keys keep existing per-image cutoffs compatible; feature/model names use actual channels.

   TARGETS.each{role->

    def actual=channel(role)

    if(actual!=role){

     new LinkedHashMap(c.getMeasurements()).each{k,v->

      def canonical=k.toString().replace(': '+actual+':',': '+role+':').replace('Custom: '+actual+' ','Custom: '+role+' ')

      if(canonical!=k)values[canonical]=v

     }

    }

   }

   def currentFeatures=new LinkedHashMap(c.getMeasurements())
   TARGETS.each{role->if(((config.channelRevisions?:[:])[role]?:0)>0){def expected=GsonTools.getInstance().toJson([source:channel(role),compartment:markerCompartment(role)]);if(c.metadata.get('ICHNOS.signalSpec.'+role)!=expected){values.keySet().removeIf{k->k.startsWith('Custom: '+role+' ')||k.startsWith('Custom: '+channel(role)+' ')};currentFeatures.keySet().removeIf{k->k.startsWith('Custom: '+channel(role)+' ')}}}}
   values.DAPI_count_vote=value(c,'DAPI QC: count vote')

   markerTargets().each{values[it+'_vote']=Double.NaN}

   out<<[cell:c,id:c.getID().toString(),regionKey:hit.key,brainRegion:hit.brainRegion,side:hit.side,values:values,featureValues:currentFeatures,savedDAPI:savedDAPI(c),manualDAPI:manualDAPI(c),manualCalls:manualCalls(c),artifact:artifact,dapi:savedDAPI(c),cFos:null,mCherry:null]

  }

  out

 }

 Map loadModels(Path base,Map cfg){

  def result=[:]

  TARGETS.each{t->

   if(t=='DAPI'&&cfg.dapiClassifier?.configured==true&&(cfg.dapiClassifier.mode in ['none','saved']||cfg.dapiClassifier.awaitingTraining==true))return
   def info=cfg.models[t]

   if(info!=null){

    def path=base.resolve(info.file.toString())

    if(!Files.isRegularFile(path)||hash(path)!=info.sha256)throw new IllegalStateException('Saved '+t+' classifier is missing or changed.')

    def model=ObjectClassifiers.readClassifier(path)

    if(model.getPathClasses().collect{it.toString()}!=(info.classNames?:['P2_'+t+'_negative','P2_'+t+'_positive']))throw new IllegalStateException('Unexpected '+t+' classifier class order.')

    def field=model.getClass().getDeclaredField('classifier');field.setAccessible(true)

    result[t]=[model:model,wrapper:field.get(model),features:info.features.collect{info.featuresAreActualChannels==true?it.toString():measurement(it.toString())},info:info]

   }

  }

  result

 }

 void votes(List rows,model,String key){

  if(model==null)return

  def valid=rows.findAll{r->model.features.every{k->def v=r.featureValues==null?r.values[k]:r.featureValues[k];model.info?.allowSentinel==true?(v!=null&&Double.isFinite(v as double)):validMeasurement(v)}}

  if(valid.isEmpty())return

  def samples=new Mat(valid.size(),model.features.size(),opencv_core.CV_32FC1),predictions=new Mat(),votes=new Mat()

  try{

   FloatBuffer b=samples.createBuffer()

   valid.each{r->model.features.each{k->b.put((r.featureValues==null?r.values[k]:r.featureValues[k]) as float)}}

   model.wrapper.predict(samples,predictions,votes)

   if(votes.rows()!=valid.size()||votes.cols()!=2)throw new IllegalStateException('Unexpected tree-vote matrix.')

   FloatBuffer v=votes.createBuffer();IntBuffer prediction=predictions.createBuffer()

   for(int i=0;i<valid.size();i++){

    int positiveIndex=(model.info?.positiveClassIndex?:0) as int;if(model.info?.positiveClassIndex==null)positiveIndex=1
    double positive=v.get(i*2+positiveIndex)

    if(!Double.isFinite(positive)||positive<0d||positive>1d||(Math.abs(positive-0.5d)>1e-6d&&(positive>0.5d?positiveIndex:1-positiveIndex)!=prediction.get(i)))throw new IllegalStateException('RF vote direction does not match native predictions.')

    valid[i].values[key]=positive

   }

  }finally{samples.close();predictions.close();votes.close()}

 }



 List score(List rows,Map p,Map models){

  normalizeProfile(p)

  rows.each{r->r.values.DAPI_count_vote=value(r.cell,'DAPI QC: count vote');markerTargets().each{r.values[it+'_vote']=Double.NaN}}

  markerTargets().each{votes(rows,models[it],it+'_vote')}

  def freshVotes=rows.findAll{regionProfile(p,it.regionKey).dapiVoteSource=='trained'}

  freshVotes.each{it.values.DAPI_count_vote=Double.NaN};votes(freshVotes,models.DAPI,'DAPI_count_vote')

  rows.each{r->

   def rp=regionProfile(p,r.regionKey),rules=dapiFilters(rp)

   markerTargets().each{r[it]=null};r.flags=[];r.dapiFailures=[];r.dapiMissing=[];r.dapiConfigured=!rules.isEmpty()

   rules.each{k,rule->def result=testRule(r,k,rule);if(result.state=='fail')r.dapiFailures<<k;else if(result.state=='missing')r.dapiMissing<<k}

   if(r.artifact){r.dapi='artifact';r.dapiReason='manual_artifact_mask'}

   else if(r.manualCalls?.get('DAPI')==false){r.dapi='ignore';r.dapiReason='manual_cell_exclusion'}

   else if(r.manualDAPI){r.dapi=r.savedDAPI;r.dapiReason='explicit_manual_'+r.savedDAPI}

   else if(!r.dapiConfigured){r.dapi='unconfigured';r.dapiReason='no_enabled_DAPI_filters'}

   else if(!r.dapiFailures.isEmpty()){r.dapi='ignore';r.dapiReason='failed_enabled_filters: '+r.dapiFailures.collect{k->(rules[k].measurement?:k)+' '+rules[k].direction+' '+rules[k].cutoff}.join('; ')}

   else if(!r.dapiMissing.isEmpty()){r.dapi='review';r.dapiReason='missing_measurements: '+r.dapiMissing.collect{k->rules[k].measurement?:k}.join('; ')}

   else{r.dapi='count';r.dapiReason='passed_all_'+rules.size()+'_enabled_DAPI_filters'}

   if(r.dapi=='count'){

    markerTargets().each{t->


     def correction=r.manualCalls?.get(t)
     if(correction!=null){r[t]=correction;return}
     def checks=markerFilters(rp,t).collect{k,rule->testRule(r,k,rule).state}
     if(markerMode(rp,t)=='classifier'){
      double v=r.values[t+'_vote'] as double
      if(models[t]!=null&&Double.isFinite(v))r[t]=v>(rp[t+'Cutoff'] as double)&&checks.every{it=='pass'}
     }else if(markerConfigured(rp,t,models)){
      r[t]=checks.contains('fail')?false:checks.contains('missing')?null:true
     }

    }

   }


   if(value(r.cell,'Custom: artifact auto suspect')>0)r.flags<<'Automatic artifact flag: review only'



   r.combined=r.dapi!='count'?r.dapi:pairUnscored(r)?'unscored':pairPositive(r)?'double_positive':r[primaryPair()[0]]?'cFos_only':r[primaryPair()[1]]?'mCherry_only':'negative'

  }

  rows

 }



 List summaries(data,entry,List rows,Map ready=null){

  def cal=data.getServer().getPixelCalibration(),scale=cal.getPixelWidthMicrons()*cal.getPixelHeightMicrons()/1e6d,prep=preparation(data,rows)

  def arts=data.getHierarchy().getAnnotationObjects().findAll{a->def s=((a.getName()?:'')+' '+(a.getPathClass()?:'')).toLowerCase(Locale.ROOT);a.getROI()?.isArea()&&a.getROI().getImagePlane()==regions(data)[0].getROI().getImagePlane()&&(s.contains('artifact')||s.contains('exclude'))}

  def union=arts.isEmpty()?null:arts.collect{it.getROI().getGeometry()}.inject{a,b->a.union(b)}

  masks(data).collect{m->

   def subset=rows.findAll{it.regionKey==m.key},accepted=subset.findAll{it.dapi=='count'}

   boolean configured=!subset.any{it.dapiConfigured==false||it.dapi=='unconfigured'}

   boolean prepared=prep[m.key].status=='READY'&&configured

   double tissue=m.geometry.getArea()*scale,excluded=union==null?0d:m.geometry.intersection(union).getArea()*scale,area=tissue-excluded

   def row=[AnimalID:animal(entry),Image:entry.getImageName(),EntryID:entry.getID(),BrainRegion:m.brainRegion,Side:m.side,RegionArea_mm2:tissue,OverlapRemoved_mm2:m.overlapRemoved*scale,ArtifactArea_mm2:excluded,AnalysedArea_mm2:area,DAPI:prepared?accepted.size():null,DAPI_ignore:prepared?subset.count{it.dapi=='ignore'}:null,DAPI_review:prepared?subset.count{it.dapi=='review'}:null,Artifact_excluded:prepared?subset.count{it.dapi=='artifact'}:null,DAPI_per_mm2:prepared&&area>0?accepted.size()/area:null]

   def isReady={String t->ready==null?true:ready[t] instanceof Collection ? m.key in ready[t] : ready[t]==true}
   markerTargets().each{t->

    int missing=accepted.count{it[t]==null},positive=accepted.count{it[t]==true}

    boolean scored=prepared&&isReady(t)&&missing==0

    row[t+'_unscored']=prepared?missing:null;row[t]=scored?positive:null;row[t+'_per_mm2']=scored&&area>0?positive/area:null

    row[t+'_percent']=scored&&row.DAPI_review==0&&accepted.size()>0?100d*positive/accepted.size():null

   }

   boolean complete=prepared&&markerTargets().every{isReady(it)}&&accepted.every{r->markerTargets().every{r[it]!=null}}
   boolean pairComplete=prepared&&markerTargets().size()>=2&&markerTargets().take(2).every{isReady(it)}&&accepted.every{r->markerTargets().take(2).every{r[it]!=null}}

   row.Double=pairComplete?accepted.count{pairPositive(it)}:null

   row.cFos_only=pairComplete?accepted.count{it[primaryPair()[0]]&&!it[primaryPair()[1]]}:null

   row.mCherry_only=pairComplete?accepted.count{!it[primaryPair()[0]]&&it[primaryPair()[1]]}:null

   row.Negative=pairComplete?accepted.count{!it[primaryPair()[0]]&&!it[primaryPair()[1]]}:null

   ['Double','cFos_only','mCherry_only','Negative'].each{t->row[t+'_per_mm2']=pairComplete&&area>0?row[t]/area:null}

   row.Status=!configured?'DAPI_FILTERS_NOT_CONFIGURED':!prepared?prep[m.key].status:complete&&row.DAPI_review==0?'DEVELOPMENT_NOT_VALIDATED':'REVIEW_OR_UNTRAINED'

   row

  }

 }

 List withMeans(List sides){

  def output=[]

  sides.groupBy{it.AnimalID+'|'+it.EntryID+'|'+it.BrainRegion}.values().each{pair->

   pair.sort{a,b->a.Side<=>b.Side}

   def first=pair[0],allSideRows=[]

   def expectedSides=config.compatibility.legacyExport==true ? ['Left','Right']:regionDefinitions().findAll{it.group==first.BrainRegion}*.side.unique()

   expectedSides.each{side->

    def row=pair.find{it.Side==side}

    if(row==null){row=first.collectEntries{k,v->[(k):null]};['AnimalID','Image','EntryID','BrainRegion'].each{row[it]=first[it]};row.Side=side;row.Status='NO_REGION_ANNOTATED'}

    allSideRows<<row

   }

   def mean=[:]

   mean.Region_sides_used=pair*.Side.join('+')

   mean.Region_number_of_sides=pair.size()

   mean.Region_mean_area_mm2=pair.every{it.AnalysedArea_mm2!=null}?pair.sum{it.AnalysedArea_mm2}/pair.size():null

   (TARGETS+['Double','cFos_only','mCherry_only','Negative']).each{t->

    boolean complete=pair.every{it[t]!=null}

    mean['Region_mean_'+t]=complete?pair.sum{it[t]}/(double)pair.size():null

    double area=pair.sum{it.AnalysedArea_mm2?:0d} as double

    mean['Region_'+t+'_per_mm2']=complete&&area>0?pair.sum{it[t]}/area:null

   }

   boolean resolved=pair.every{it.DAPI_review==0&&it.DAPI!=null}

   (markerTargets()+['Double']).each{t->

    double dapi=pair.sum{it.DAPI?:0} as double

    mean['Region_'+t+'_percent']=resolved&&pair.every{it[t]!=null}&&dapi>0?100d*pair.sum{it[t]}/dapi:null

   }

   mean.Region_status=pair.any{!(it.Status in ['DEVELOPMENT_NOT_VALIDATED'])}?'INCOMPLETE_OR_REVIEW':'DEVELOPMENT_NOT_VALIDATED'

   allSideRows.eachWithIndex{row,i->mean.each{k,v->row[k]=i==0?v:null};output<<row}

  }

  output.sort{a,b->compareSubjects(a.AnimalID,b.AnimalID)?:regionDefinitions()*.group.unique().indexOf(a.BrainRegion)<=>regionDefinitions()*.group.unique().indexOf(b.BrainRegion)?:a.Side<=>b.Side}

 }



 void backupSave(project,entry,data){

  def dir=statePath(project,'backups').resolve(stamp()+'_entry_'+entry.getID());Files.createDirectories(dir)

  def path=entry.getEntryPath().resolve('data.qpdata')

  if(Files.exists(path))Files.copy(path,dir.resolve('before.qpdata'))

  entry.saveImageData(data)

 }

 void saveLabels(project,entry,data){

  backupSave(project,entry,data)

  TARGETS.each{t->entry.putMetadataValue('P2.Labels.'+t,data.getHierarchy().getCellObjects().count{it.getMetadata().get('P2.truth.'+t) in ['positive','negative']}.toString())}

  project.syncChanges()

 }

 def classifierOptions(project){new GroovyShell(getClassLoader()).evaluate(project.getPath().getParent().resolve('scripts/ichnos/ClassifierOptions.groovy').toFile())}

 boolean dapiClassifierAvailable(){def p=config.dapiClassifier; p==null||p.configured!=true||p.mode=='saved'||(p.mode=='trained'&&config.models.DAPI!=null&&p.awaitingTraining!=true)}
 void applyDAPIClassifierPolicy(Map p){
  def policy=config.dapiClassifier
  if(policy?.configured!=true)return
  def profiles=[p]+p.regions.values().toList()
  profiles.each{rp->
   if(policy.mode=='none'||(policy.mode=='trained'&&(config.models.DAPI==null||policy.awaitingTraining==true))){
    rp.filters.values().findAll{it.measurement=='DAPI_count_vote'}.each{it.active=false}
   }else if(((rp.dapiClassifierPolicyRevision?:0) as int)!=((policy.revision?:0) as int)){
    rp.dapiVoteSource=policy.mode=='saved'?'saved':'trained'
    def rule=rp.filters.DAPI_vote_min
    if(rule==null)rp.filters.DAPI_vote_min=rule=[measurement:'DAPI_count_vote',target:'DAPI',direction:'min',cutoff:0.5d,reviewOnly:false]
    rule.active=true
   }
   rp.dapiClassifierPolicyRevision=(policy.revision?:0) as int
  }
 }

 Map train(project,String target){

  if(!(target in TARGETS))throw new IllegalArgumentException('Unknown training target.')

  def cfg=settings(project),base=project.getPath().getParent(),features=FEATURES[target],examples=[],animals=[] as Set

  def trainingModels=target=='DAPI' ? [:] : loadModels(base,cfg)

  project.getImageList().findAll{(it.getMetadataValue('P2.Labels.'+target)?:'0').toInteger()>0}.each{e->

   if(animal(e) in cfg.heldOutAnimals)return

   def d=e.readImageData()

   try{

    def eligible=rows(d)

    if(target!='DAPI')score(eligible,profile(cfg,e),trainingModels)

    eligible.each{r->

     def truth=r.cell.getMetadata().get('P2.truth.'+target)
     if(((r.cell.metadata.get('P2.truth.'+target+'.revision')?:'0') as int)!=((cfg.channelRevisions?.get(target)?:0) as int))return

     if(!(truth in ['positive','negative']))return

     if(target!='DAPI'&&r.dapi!='count')return

     def vals=features.collect{k->r.featureValues==null?r.values[k]:r.featureValues[k]}

     if(vals.any{!validMeasurement(it)})throw new IllegalStateException('Missing '+target+' feature on '+e.getImageName()+' cell '+r.id)

     examples<<[entryId:e.getID(),animal:animal(e),region:r.regionKey,cellID:r.id,values:vals,target:truth=='positive'?1:0,truth:truth]

     animals.add(animal(e))

    }

   }finally{d.getServer().close()}

  }

  def counts=examples.countBy{it.truth}

  if((counts.positive?:0)<10||(counts.negative?:0)<10)throw new IllegalStateException('Label at least 10 positive/real and 10 negative/false examples first. Current: '+counts)

  def wrapper=OpenCVClassifiers.createStatModel(RTrees.class)

  def training=classifierOptions(project).parameters(cfg,target,features.size())
  def params=new LinkedHashMap(training);params.remove('seed')
  opencv_core.setRNGSeed((training.seed as Number).intValue())

  ParameterList.updateParameterList(wrapper.getParameterList(),params.collectEntries{k,v->[(k):v.toString()]},Locale.US)

  def samples=new Mat(examples.size(),features.size(),opencv_core.CV_32FC1),targets=new Mat(examples.size(),1,opencv_core.CV_32SC1),td=null

  def classifier

  try{

   FloatBuffer sb=samples.createBuffer();IntBuffer tb=targets.createBuffer()

   examples.each{r->r.values.each{sb.put(it as float)};tb.put(r.target as int)}

   td=wrapper.createTrainData(samples,targets,null,false);wrapper.train(td)

   if(!wrapper.isTrained())throw new IllegalStateException('Training failed.')

   def prefix=config.compatibility.legacyPreparation==true?'P2_'+target+'_':'ICHNOS '+label(target)+' ';def pathClasses=[PathClass.fromString(prefix+'negative'),PathClass.fromString(prefix+'positive')]

   classifier=OpenCVMLClassifier.create(wrapper,PathObjectFilter.CELLS,FeatureExtractors.createMeasurementListFeatureExtractor(features),pathClasses)

  }finally{if(td!=null)td.close();samples.close();targets.close()}

  def tag=stamp(),relative='classifiers/object_classifiers/ICHNOS_'+label(target).replaceAll(/[^A-Za-z0-9_-]/,'_')+'_'+tag+'.json',path=base.resolve(relative)

  Files.createDirectories(path.getParent());ObjectClassifiers.writeClassifier(classifier,path)

  def report=[target:target,channel:label(target),featuresAreActualChannels:true,classNames:classifier.getPathClasses().collect{it.toString()},file:relative,sha256:hash(path),features:features,nuclei:examples.size(),classes:counts,animals:animals.toList().sort(),parameters:params,seed:training.seed,positiveClassIndex:1,heldOutAnimals:cfg.heldOutAnimals,independentlyValidated:false,developmentOnly:true,labelsAreHumanMetadata:true]

  json(statePath(project,'training/'+target+'_'+tag+'/training.json'),[report:report,examples:examples])

  Files.copy(statePath(project,'settings.json'),statePath(project,'training/'+target+'_'+tag+'/settings_before.json'))

  cfg.models[target]=report
  if(target=='DAPI'){
   def old=cfg.dapiClassifier?:[revision:0]
   cfg.dapiClassifier=[configured:true,mode:'trained',intent:'train',awaitingTraining:false,revision:((old.revision?:0) as int)+1]
  }
  json(statePath(project,'settings.json'),cfg)

  report

 }





 Map applyDAPI(project,entry,data,List rows,Map cfg,Map p,Collection requested=null){

  if(!selected(cfg,entry))throw new IllegalStateException('Use the selected analysis image for this animal.')

  normalizeProfile(p)

  def present=regions(data).collect{regionKey(it)}

  if(requested!=null&&(requested.isEmpty()||requested.any{!(it in present)}))throw new IllegalArgumentException('Choose existing DAPI destination regions.')
  def configured=present.findAll{(requested==null||it in requested)&&!dapiFilters(regionProfile(p,it)).isEmpty()}

  if(configured.isEmpty())throw new IllegalStateException('Enable at least one DAPI cutoff in the region you want to apply.')

  def prep=preparation(data,rows),targets=rows.findAll{it.regionKey in configured}
  requireSignalMeasurements(targets,p,['DAPI'])

  if(configured.any{prep[it].status!='READY'})throw new IllegalStateException('Prepare DAPI in the configured regions first.')

  if(targets.any{it.dapi=='unconfigured'})throw new IllegalStateException('Refresh the combined DAPI preview before applying.')

  targets.each{r->

   def cell=r.cell,meta=cell.getMetadata()

   if(!meta.containsKey('P2.dapi.base_state')||r.manualDAPI)meta.put('P2.dapi.base_state',r.savedDAPI)

   meta.put('P2.dapi.manual_override',r.manualDAPI.toString())

   meta.put('P2.dapi.state',r.dapi);meta.put('P2.region',r.regionKey)

   meta.put('P2.dapi.policy','enabled_filters_v1');meta.put('P2.dapi.reason',r.dapiReason)

   meta.put('P2.dapi.failed_filters',r.dapiFailures.join('; '));meta.put('P2.dapi.missing_filters',r.dapiMissing.join('; '))

   meta.put('P2.dapi.settings_revision',p.revision.toString())

   markerTargets().each{meta.put('P2.'+it+'.state','unscored')}

   String cls=r.dapi=='count'?'DAPI_QC_count':r.dapi=='ignore'?'DAPI_QC_ignore':r.dapi=='artifact'?'artifact_excluded':'DAPI_QC_review'

   cell.setPathClass(PathClass.fromString(cls));meta.put('P2.last_assigned_class',cls)

  }

  data.getHierarchy().fireObjectClassificationsChangedEvent(this,targets*.cell)

  data.setChanged(true);backupSave(project,entry,data)

  entry.putMetadataValue('P2.DAPI.Applied',configured.size()==present.size()?'Yes':'Partial')

  entry.putMetadataValue('P2.DAPI.AppliedRegions',configured.join(';'))

  entry.putMetadataValue('P2.DAPI.Policy','enabled_filters_v1')

  entry.putMetadataValue('P2.DAPI.SettingsRevision',p.revision.toString())

  markerApplications(project).recordDAPI(this,entry,p,cfg,configured,present)

  project.syncChanges()

  [count:targets.count{it.dapi=='count'},ignore:targets.count{it.dapi=='ignore'},review:targets.count{it.dapi=='review'},artifact:targets.count{it.dapi=='artifact'},appliedRegions:configured,pendingRegions:present.findAll{!(it in configured)},markers:'UNSCORED',status:'DAPI_FILTERS_APPLIED']

 }



 void apply(project,entry,data,List rows,Map cfg,Map p){
  requireSignalMeasurements(rows,p)

  if(regions(data).any{dapiFilters(regionProfile(p,regionKey(it))).isEmpty()})throw new IllegalStateException('Configure enabled DAPI cutoffs for every outlined region before applying markers.')

  if(!requiredRegionsPresent(data))throw new IllegalStateException('Outline at least one side of every required region group: '+config.requiredRegionGroups);

  if(!selected(cfg,entry))throw new IllegalStateException('Select this image as the one analysis image for this animal first.')

  def prep=preparation(data,rows);if(prep.any{k,v->v.status!='READY'})throw new IllegalStateException('Prepare DAPI in every outlined region first: '+prep.collectEntries{k,v->[(k):v.status]})

  requireMarkers(data,p,cfg.models)

  rows.each{r->

   def c=r.cell

   if(!c.getMetadata().containsKey('P2.dapi.base_state')||r.manualDAPI)c.getMetadata().put('P2.dapi.base_state',r.savedDAPI)

   c.getMetadata().put('P2.dapi.manual_override',r.manualDAPI.toString())

   c.getMetadata().put('P2.dapi.state',r.dapi)

   markerTargets().each{t->c.getMetadata().put('P2.'+t+'.state',r[t]==null?'unscored':r[t]?'positive':'negative')}

   c.getMetadata().put('P2.dapi.policy','enabled_filters_v1');c.getMetadata().put('P2.dapi.reason',r.dapiReason)

   c.getMetadata().put('P2.region',r.regionKey)

   c.getMetadata().put('P2.settings.revision',p.revision.toString())

   c.getMetadata().put('P2.QC.review',r.flags.join('; '))

   String cls=r.dapi=='count'?'DAPI_QC_count'+markerTargets().findAll{r[it]==true}.collect{': '+channel(it)}.join(''):r.dapi=='ignore'?'DAPI_QC_ignore':r.dapi=='artifact'?'artifact_excluded':'DAPI_QC_review'

   c.setPathClass(PathClass.fromString(cls));c.getMetadata().put('P2.last_assigned_class',cls)

  }

  data.getHierarchy().fireObjectClassificationsChangedEvent(this,rows*.cell)

  data.setChanged(true);backupSave(project,entry,data)

  entry.putMetadataValue('P2.DAPI.Policy','enabled_filters_v1');entry.putMetadataValue('P2.Applied','Yes');entry.putMetadataValue('P2.SettingsRevision',p.revision.toString())

  markerApplications(project).recordFull(this,entry,p,cfg,regions(data).collect{regionKey(it)})

  project.syncChanges()

 }

 String exportHeader(String key){
  if(key=='AnimalID')return 'SampleID';if(key=='BrainRegion')return 'Region'
  key.replaceAll('(^|_)(cFos_only|mCherry_only|Double|'+rolePattern()+')(?=_|$)'){all,prefix,role->
   String actual
   if(role=='Double')actual=primaryPair().collect{channel(it)}.join('_')+'_double_positive'
   else if(role in ['cFos_only','mCherry_only'])actual=primaryPair().size()<2?role:channel(primaryPair()[role=='cFos_only'?0:1])+(primaryPair()==['cFos','mCherry']?'_only':'_only_in_primary_pair')
   else actual=channel(role)
   prefix+actual.replaceAll(/[^\p{L}\p{N}_-]+/,'_')
  }
 }
 String csv(v){if(v==null)return '';def s=v.toString();s.contains(',')||s.contains('"')||s.contains('\n')?'"'+s.replace('"','""')+'"':s}



 Map applySelected(project,currentData=null,boolean preflightOnly=true){

  def cfg=settings(project),base=project.getPath().getParent(),entries=project.getImageList().findAll{selected(cfg,it)}

  if(entries.isEmpty())throw new IllegalStateException('Choose one analysis image per animal first.')

  if(cfg.selectedImages.size()!=entries.size())throw new IllegalStateException('One or more selected image IDs are missing from this project.')

  def models=loadModels(base,cfg),report=[]

  entries.sort{a,b->compareSubjects(animal(a),animal(b))}.each{entry->

   boolean live=currentData!=null&&project.getEntry(currentData)?.getID()==entry.getID()

   def data=live?currentData:entry.readImageData()

   try{

    def rows=rows(data),p=profile(cfg,entry),prep=preparation(data,rows)

    report<<[animal:animal(entry),image:entry.getImageName(),regions:prep.collectEntries{k,v->[(k):v.status]},signalMeasurementsReady:unmeasuredSignalFilters(rows,p).isEmpty(),dapiFiltersConfigured:regions(data).every{!dapiFilters(regionProfile(p,regionKey(it))).isEmpty()},bothBrainRegions:requiredRegionsPresent(data),modelsReady:regions(data).every{a->markerTargets().every{t->markerConfigured(regionProfile(p,regionKey(a)),t,models)}}]

   }finally{if(!live)data.getServer().close()}

  }

  if(preflightOnly)return [preflightOnly:true,images:report]

  if(report.any{!it.modelsReady})throw new IllegalStateException('Choose a trained classifier or enable fluorescence cutoffs for each marker and region before applying.')

  if(report.any{!it.signalMeasurementsReady||!it.dapiFiltersConfigured||!it.bothBrainRegions||it.regions.any{k,v->v!='READY'}})throw new IllegalStateException('DAPI preparation or enabled signal measurements are incomplete. Run preflight; prepare nuclei or use Update measurements on the affected images.')

  def run=statePath(project,'runs/'+stamp()+'_selected_images')

  json(run.resolve('settings.json'),cfg)

  def done=[]

  try{

   entries.each{entry->

    boolean live=currentData!=null&&project.getEntry(currentData)?.getID()==entry.getID()

    def data=live?currentData:entry.readImageData()

    try{

     def objects=rows(data),p=profile(cfg,entry)

     score(objects,p,models);apply(project,entry,data,objects,cfg,p)

     done<<entry.getID()

     json(run.resolve('progress.json'),[completed:done,total:entries.size(),status:'RUNNING'])

    }finally{if(!live)data.getServer().close()}

   }

   def output=exportSaved(project)

   json(run.resolve('progress.json'),[completed:done,total:entries.size(),status:'COMPLETE',output:output])

   output

  }catch(Throwable ex){json(run.resolve('progress.json'),[completed:done,total:entries.size(),status:'STOPPED',error:ex.toString()]);throw ex}

 }

 Map exportSaved(project,Closure progress=null){

  def cfg=settings(project),base=project.getPath().getParent(),all=[]


  def applications=markerApplications(project)
  def appliedEntries=project.getImageList().findAll{selected(cfg,it)&&applications.hasSaved(it)}
  appliedEntries.eachWithIndex{e,index->
   progress?.call('CSV only (no image changes): reading saved counts '+(index+1)+'/'+appliedEntries.size()+' — '+e.getImageName())
   def d=e.readImageData()
   try{
    def r=rows(d),p=profile(cfg,e),keys=regions(d).collect{regionKey(it)},components=applications.components(this,e,keys)
    def staleByRegion=keys.collectEntries{k->[(k):applications.stale(this,components[k]?:[:],regionProfile(p,k),cfg)]}
    r.each{x->x.dapi=x.cell.getMetadata().get('P2.dapi.state')?:x.savedDAPI;markerTargets().each{t->x[t]=x.cell.getMetadata().get('P2.'+t+'.state')=='positive'?true:x.cell.getMetadata().get('P2.'+t+'.state')=='negative'?false:null};x.dapiConfigured=components[x.regionKey]?.DAPI!=null&&!staleByRegion[x.regionKey].contains('DAPI')}
    def ready=markerTargets().collectEntries{t->[(t):keys.findAll{k->components[k]?[t]!=null&&!staleByRegion[k].any{it in ['DAPI',t]}}]}
    def output=summaries(d,e,r,ready)
    output.each{row->
     def key=regionDefinitions().find{it.group==row.BrainRegion&&it.side==row.Side}?.key
     def warnings=staleByRegion[key]
     if(warnings)row.Status='NOT_REAPPLIED: '+warnings.join('+')+'; '+row.Status
    }
    all.addAll(output)
   }finally{d.getServer().close()}
  }

  if(all.isEmpty())throw new IllegalStateException('No images have been applied with the new pipeline yet; no final CSV was produced.')

  progress?.call('Combining left/right counts and writing the CSV...')
  all=withMeans(all)

  def csvHelper=base.resolve('scripts/ichnos/ResultsCsv.groovy')
  if(!Files.isRegularFile(csvHelper))throw new IllegalStateException('The CSV export helper is missing: '+csvHelper)
  def result=new GroovyShell(getClassLoader()).evaluate(csvHelper.toFile()).write(this,project,all)
  if(config.compatibility.legacyExport==true&&Files.exists(statePath(project,'report_template/ICHNOS_results_template.xlsx'))){
   progress?.call('Writing the Excel workbook; formulas calculate when opened...')
   def helper=base.resolve('scripts/ichnos/ResultsWorkbook.groovy')
   if(!Files.exists(helper))throw new IllegalStateException('The Excel results helper is missing: '+helper)
   def report=new GroovyShell(getClassLoader()).evaluate(helper.toFile()).export(project,this,all,cfg)
   result.workbook=report.file;result.workbookStatus=report.status
  }
  result

 }

}

return new ICHNOSAnalysisCore()

