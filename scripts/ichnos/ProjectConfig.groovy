
import java.nio.file.*
import qupath.lib.io.GsonTools

class ICHNOSProjectConfig {
 // Settings from the earliest format omit explicit region mappings.
 private static final List<String> PREVIOUS_REGION_GROUPS = ['Claustrum', 'Insula']

 private static List<Map> previousRegions() {
  PREVIOUS_REGION_GROUPS.collectMany { group ->
   ['Left', 'Right'].collect { side ->
    String key = group + '_' + side.substring(0, 1)
    [key:key, matchBy:'classification', annotation:key, group:group, side:side]
   }
  }
 }
 static Path find(project) {
  Path projectPath = project.getPath()
  Path base = projectPath.getParent()
  Path current = base.resolve('ichnos/settings.json')
  if (Files.isRegularFile(current)) return current

  // Earlier installs stored the same settings structure in a project-specific directory.
  List<Path> matches = []
  Files.list(base).withCloseable { children ->
   children.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.forEach { folder ->
    Path candidate = folder.resolve('settings.json')
    if (!Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) return
    Map settings
    try {
     settings = readSettings(candidate)
    } catch (com.google.gson.JsonParseException ignored) {
     return
    }
    if (settings != null &&
     (settings.projectFile == null || settings.projectFile == projectPath.getFileName().toString()) &&
     ['images','selectedImages','models'].every { settings[it] instanceof Map } &&
     (settings.storageFolder == null || settings.storageFolder == folder.getFileName().toString())) {
     matches.add(candidate)
    }
   }
  }
  if (matches.size() > 1)
   throw new IllegalStateException('Multiple ICHNOS settings folders match this project. Keep the intended settings folder with the project.')
  matches ? matches[0] : null
 }

 private static Map readSettings(Path path) {
  GsonTools.getInstance().fromJson(Files.readString(path), Map)
 }

 static Map copy(Map m){GsonTools.getInstance().fromJson(GsonTools.getInstance().toJson(m),Map)}
 static Map normalize(Map input,String filename){
  def cfg=copy(input)
  int old=(cfg.schemaVersion?:4) as int
  if(!(old in [1,2,3,4]))throw new IllegalArgumentException('Unsupported ICHNOS project settings version.')
  if(cfg.projectFile!=null&&cfg.projectFile!=filename)throw new IllegalStateException('Settings belong to '+cfg.projectFile+', not '+filename+'. Use Project setup in the intended project.')
  boolean legacy=old<4||cfg.compatibility?.legacyPreparation==true
  cfg.schemaVersion=4;cfg.projectFile=filename
  cfg.storageFolder = cfg.storageFolder ?: 'ichnos'
  if (!(cfg.storageFolder ==~ /[A-Za-z0-9][A-Za-z0-9_-]*/))
   throw new IllegalArgumentException('Use a project-relative settings folder name.')
  cfg.channels=cfg.channels?:[nuclear:'DAPI',anatomicalGuide:'',markers:['cFos','mCherry']]
  cfg.channels.markerCompartments=cfg.channels.markerCompartments?:cfg.channels.markers.withIndex().collect{v,i->i==0?'nucleus':'cell'}
  cfg.channels.markerIds=cfg.channels.markerIds?:cfg.channels.markers.withIndex().collect{v,i->i==0?'cFos':i==1?'mCherry':'Marker'+(i+1)}
  cfg.channelCatalog=cfg.channelCatalog?:[:];cfg.channelRevisions=cfg.channelRevisions?:[:];cfg.regionCatalog=cfg.regionCatalog?:[:]
  cfg.channels.markerIds.eachWithIndex{id,i->cfg.channelCatalog[id]=[source:cfg.channels.markers[i],compartment:cfg.channels.markerCompartments[i]]}
  cfg.regions=cfg.containsKey('regions')?cfg.regions:(legacy ? previousRegions() : [])
  cfg.regions.each{r->cfg.regionCatalog[r.key]=copy(r)}
  cfg.overlapPolicy=cfg.overlapPolicy?:(legacy?'priority':'reject')
  cfg.requiredRegionGroups=cfg.requiredRegionGroups?:(legacy ? PREVIOUS_REGION_GROUPS.toList() : [])
  cfg.compatibility=cfg.compatibility?:[legacyPreparation:legacy,legacyExport:legacy]
  cfg.detector=cfg.detector?:[method:'stardist',model:'models/dsb2018_heavy_augment.pb',pixelSize:0.5d,threshold:0.35d,cellExpansion:1d]
  cfg.models=cfg.models?:[:];cfg.images=cfg.images?:[:];cfg.selectedImages=cfg.selectedImages?:[:];cfg.heldOutAnimals=cfg.heldOutAnimals?:[]
  cfg.dapiClassifier=cfg.dapiClassifier?:[configured:false,mode:cfg.models.DAPI!=null?'trained':legacy?'saved':'none',intent:'existing',revision:0]
  cfg.trainingParameters=cfg.trainingParameters?:[:]
  cfg.projectSetupComplete=cfg.projectSetupComplete==true
  validate(cfg);cfg
 }
 static void validate(Map cfg){
  if(!(cfg.dapiClassifier.mode in ['none','saved','trained'])||!(cfg.dapiClassifier.intent in ['none','existing','train']))throw new IllegalArgumentException('Choose a valid DAPI classifier option.')
  def ch=cfg.channels
  if(!(ch?.nuclear instanceof String)||!ch.nuclear.trim()||!(ch.markers instanceof List)||ch.markers.any{!(it instanceof String)||!it.trim()})throw new IllegalArgumentException('Choose a nuclear counterstain and valid additional analysis channels.')
  def names=[ch.nuclear]+ch.markers
  if(names.collect{it.toLowerCase(Locale.ROOT)}.unique().size()!=names.size())throw new IllegalArgumentException('Each included channel must use a different image channel.')
  if(ch.markerCompartments.size()!=ch.markers.size()||ch.markerCompartments.any{!(it in ['nucleus','cell'])})throw new IllegalArgumentException('Choose nucleus or cell-body signal for each analysis channel.')
  if(ch.markerIds.size()!=ch.markers.size()||ch.markerIds.unique(false).size()!=ch.markerIds.size()||ch.markerIds.any{!(it==~ /[A-Za-z][A-Za-z0-9_]*/)||it in ['DAPI','Double','All']})throw new IllegalArgumentException('Each marker needs its own internal identity.')
  if(!(cfg.regions instanceof List)||cfg.regions.isEmpty())throw new IllegalArgumentException('Add at least one analysis region.')
  cfg.regions.each{r->
   if(!r.key?.trim()||!r.annotation?.trim()||!r.group?.trim()||!(r.matchBy in ['classification','name'])||!(r.side in ['Left','Right','Single']))throw new IllegalArgumentException('Each region needs an annotation, group, and Left, Right or Single side.')
   if(r.key.length()>200)throw new IllegalArgumentException('Region names must be at most 200 characters.')
  }
  if(cfg.regions*.key.unique().size()!=cfg.regions.size())throw new IllegalArgumentException('Region names must be unique.')
  if(cfg.regions.groupBy{it.group+'|'+it.side}.any{k,v->v.size()>1})throw new IllegalArgumentException('Use one region per group and side; give unpaired regions separate groups.')
  if(!(cfg.overlapPolicy in ['reject','priority']))throw new IllegalArgumentException('Choose an overlap policy.')
  def d=cfg.detector
  if(!(d.method in ['stardist','existing'])||!Double.isFinite(d.pixelSize as double)||(d.pixelSize as double)<=0||!Double.isFinite(d.threshold as double)||(d.threshold as double)<=0||(d.threshold as double)>=1||!Double.isFinite(d.cellExpansion as double)||(d.cellExpansion as double)<0)throw new IllegalArgumentException('Check the detector resolution, threshold and cell expansion.')
 }
 static Object canonical(Object value){
  if(value instanceof Map){def out=new TreeMap();value.each{k,v->out[k]=canonical(v)};return out}
  if(value instanceof Collection)return value.collect{canonical(it)}
  value
 }
 static String structuralSignature(Map cfg){
  GsonTools.getInstance().toJson(canonical([channels:cfg.channels,regions:cfg.regions,overlapPolicy:cfg.overlapPolicy,requiredRegionGroups:cfg.requiredRegionGroups]))
 }
 static Map load(project){
  def path=find(project)
  if(path==null)throw new IllegalStateException('Run ICHNOS Project setup first.')
  Map raw = readSettings(path)
  raw.storageFolder = raw.storageFolder ?: path.getParent().getFileName().toString()
  normalize(raw, project.getPath().getFileName().toString())
 }
 static boolean locked(Map cfg){!cfg.images.isEmpty()||cfg.models.values().any{it.imported!=true}}
 static Map save(project,Map proposed){
  def cfg=normalize(proposed,project.getPath().getFileName().toString()),oldPath=find(project)
  if(oldPath!=null){
   def old=load(project)
   def revisions=new GroovyShell(ICHNOSProjectConfig.class.classLoader).evaluate(project.getPath().getParent().resolve('scripts/ichnos/SetupRevision.groovy').toFile())
   cfg=revisions.revise(ICHNOSProjectConfig,old,cfg)
  }
  def path=project.getPath().getParent().resolve(cfg.storageFolder+'/settings.json')
  Files.createDirectories(path.getParent())
  if(Files.exists(path)){
   def backup=path.getParent().resolve('backups/setup_'+new java.text.SimpleDateFormat('yyyyMMdd-HHmmss-SSS').format(new Date())+'.json')
   Files.createDirectories(backup.getParent());Files.copy(path,backup)
  }
  def temp=Files.createTempFile(path.getParent(),'setup_','.json')
  try{Files.writeString(temp,GsonTools.getInstance(true).toJson(cfg));Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)}finally{Files.deleteIfExists(temp)}
  cfg
 }
}
return ICHNOSProjectConfig
