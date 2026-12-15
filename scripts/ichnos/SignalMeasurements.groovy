
import java.nio.file.*
import java.security.MessageDigest
import java.security.DigestOutputStream
import java.awt.Color
import java.awt.RenderingHints
import java.awt.Rectangle
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.index.strtree.STRtree
import qupath.lib.io.GsonTools
import qupath.lib.regions.RegionRequest

class ICHNOSSignalMeasurements {
 static def flexible(project,core){new GroovyShell(core.getClassLoader()).evaluate((project!=null?project.getPath().getParent():Path.of(core.config.runtimeRoot.toString())).resolve('scripts/ichnos/FlexibleSignals.groovy').toFile())}
 static boolean flexibleMode(core){core.config.compatibility.legacyPreparation!=true||(core.config.setupRevision?:0)>0}
 static boolean needsRefresh(core,cell){core.TARGETS.any{t->((core.config.channelRevisions?:[:])[t]?:0)>0&&cell.metadata.get('ICHNOS.signalSpec.'+t)!=spec(core,t)}}
 static String spec(core,String t){qupath.lib.io.GsonTools.getInstance().toJson([source:core.channel(t),compartment:core.markerCompartment(t)])}
 static boolean refreshField(core,cell,String key){core.TARGETS.any{t->((core.config.channelRevisions?:[:])[t]?:0)>0&&cell.metadata.get('ICHNOS.signalSpec.'+t)!=spec(core,t)&&key.startsWith('Custom: '+core.channel(t)+' ')}}
 static void stamp(core,cell){core.TARGETS.each{t->cell.metadata.put('ICHNOS.signalSpec.'+t,spec(core,t))}}
 static Class pixelOps
 static synchronized Class ops(project,core){
  if(pixelOps==null)pixelOps=new GroovyShell(core.getClassLoader()).evaluate(project.getPath().getParent().resolve('scripts/ichnos/PixelOps.groovy').toFile())
  pixelOps
 }
 // Kept for compatibility: preparation now adds signal fields after its original workflow.
 static Map recipe(){[pixelUm:0.5d,tilePixels:256,paddingUm:32d,maxPixels:1048576,somaUm:3d,ringUm:10d,minRing:50,smooth:1,shapeUm:6d,fraction:0.5d,sampleGrid:8,samplePatch:64]}
 static String fingerprint(data){
  def digest=MessageDigest.getInstance('SHA-256')
  def stream=new DigestOutputStream(OutputStream.nullOutputStream(),digest)
  def writer=new OutputStreamWriter(stream,java.nio.charset.StandardCharsets.UTF_8)
  def gson=GsonTools.getInstance()
  data.getHierarchy().getCellObjects().sort{it.getID().toString()}.each{c->
   gson.toJson([id:c.getID().toString(),roi:c.getROI()?.getGeometry()?.toText(),nucleus:c.getNucleusROI()?.getGeometry()?.toText(),cls:c.getPathClass()?.toString(),measurements:new TreeMap(c.getMeasurements()),metadata:new TreeMap(c.getMetadata())],writer);writer.write('\n')
  }
  data.getHierarchy().getAnnotationObjects().sort{it.getID().toString()}.each{a->
   gson.toJson([id:a.getID().toString(),roi:a.getROI()?.toString(),geometry:a.getROI()?.getGeometry()?.toText(),cls:a.getPathClass()?.toString(),name:a.getName(),metadata:new TreeMap(a.getMetadata())],writer);writer.write('\n')
  }
  writer.close();digest.digest().encodeHex().toString()
 }
 static List fields(core){
  if(flexibleMode(core))return core.TARGETS.collectMany{t->['local background','median - background','contrast','elongation','edge drop'].collect{'Custom: '+core.channel(t)+' '+it}}
  def out=['Custom: DAPI nucleus median','Custom: DAPI local background','Custom: DAPI median - background','Custom: DAPI elongation','Custom: DAPI signal shape radius um','Custom: DAPI signal shape fraction']
  ['DAPI','cFos','mCherry'].each{t->['contrast','contrast offset estimate','contrast denominator floor','background median'].each{suffix->out<<'Custom: '+t+' '+suffix}}
  out.collect{core.measurement(it)}
 }
 static List required(core){if(flexibleMode(core))return core.TARGETS.collectMany{t->['local background','median - background','contrast','elongation','edge drop'].collect{'Custom: '+core.channel(t)+' '+it}};['Custom: DAPI median - background','Custom: DAPI elongation','Custom: cFos contrast','Custom: mCherry contrast'].collect{core.measurement(it)}}
 static Rectangle bounds(server,Envelope env){
  int x=Math.max(0,(int)Math.floor(env.getMinX())),y=Math.max(0,(int)Math.floor(env.getMinY()))
  int x2=Math.min(server.getWidth(),(int)Math.ceil(env.getMaxX())),y2=Math.min(server.getHeight(),(int)Math.ceil(env.getMaxY()))
  if(x2<=x||y2<=y)throw new IllegalStateException('A measurement lies outside the image.')
  new Rectangle(x,y,x2-x,y2-y)
 }
 static Map read(server,Rectangle rect,double down,roi,Map options,Map stats){
  long estimate=(long)Math.ceil(rect.width/down)*(long)Math.ceil(rect.height/down)
  if(estimate>options.maxPixels)throw new IllegalStateException('Measurement block exceeds its fixed pixel budget.')
  def image=server.readRegion(RegionRequest.createInstance(server.getPath(),down,(int)rect.x,(int)rect.y,(int)rect.width,(int)rect.height,roi.getZ(),roi.getT()))
  def raster=image.getRaster()
  long pixels=(long)raster.getWidth()*raster.getHeight()
  if(pixels>options.maxPixels)throw new IllegalStateException('Image server returned an oversized measurement block.')
  stats.reads=(stats.reads?:0)+1;stats.maxRasterPixels=Math.max((stats.maxRasterPixels?:0) as long,pixels)
  [raster:raster,rect:rect,sx:rect.width/(double)raster.getWidth(),sy:rect.height/(double)raster.getHeight()]
 }
 static Map offsets(server,roi,int[] indexes,double down,Class px,Map options,Map stats){
  double pw=server.getPixelCalibration().getPixelWidthMicrons()
  def env=new Envelope(roi.getGeometry().getEnvelopeInternal());env.expandBy(20d/pw)
  def rect=bounds(server,env)
  int span=Math.max(1,(int)Math.ceil((options.samplePatch as int)*down))
  int nx=Math.min(options.sampleGrid as int,Math.max(1,(int)Math.ceil(rect.width/(double)span)))
  int ny=Math.min(options.sampleGrid as int,Math.max(1,(int)Math.ceil(rect.height/(double)span)))
  def parts=[[],[],[]]
  for(int y=0;y<ny;y++)for(int x=0;x<nx;x++){
   int rw=Math.min(span,rect.width),rh=Math.min(span,rect.height)
   int rx=(int)Math.round(rect.x+(x+0.5d)*rect.width/nx-rw/2d),ry=(int)Math.round(rect.y+(y+0.5d)*rect.height/ny-rh/2d)
   rx=Math.max(rect.x,Math.min(rect.x+rect.width-rw,rx));ry=Math.max(rect.y,Math.min(rect.y+rect.height-rh,ry))
   def patch=read(server,new Rectangle(rx,ry,rw,rh),down,roi,options,stats),raster=patch.raster
   for(int k=0;k<3;k++)parts[k]<<raster.getSamples(0,0,raster.getWidth(),raster.getHeight(),indexes[k],(float[])null)
  }
  double[] values=new double[3]
  for(int k=0;k<3;k++)values[k]=px.percentilesOf(parts[k],[0.1d] as double[])[0]
  [values:values,patches:nx*ny]
 }
 static int[] paint(List records,Map block,Class px){
  int w=block.raster.getWidth(),h=block.raster.getHeight()
  def image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB),g=image.createGraphics()
  try{
   g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_OFF)
   g.scale(1d/(block.sx as double),1d/(block.sy as double));g.translate(-block.rect.x as double,-block.rect.y as double)
   records.eachWithIndex{record,i->g.setColor(new Color(i+1));g.fill(record.cell.getNucleusROI().getShape())}
  }finally{g.dispose()}
  px.lowBits(((DataBufferInt)image.getRaster().getDataBuffer()).getData())
 }

 static List blockRecords(server,List targets,STRtree index,roi,int[] indexes,double down,Class px,Map options,Map stats){
  def env=new Envelope()
  targets.each{record->env.expandToInclude(record.cell.getROI().getGeometry().getEnvelopeInternal());env.expandToInclude(record.cell.getNucleusROI().getGeometry().getEnvelopeInternal())}
  double pw=server.getPixelCalibration().getPixelWidthMicrons()
  env.expandBy((options.paddingUm as double)/pw)
  def rect=bounds(server,env)
  long estimate=(long)Math.ceil(rect.width/down)*(long)Math.ceil(rect.height/down)
  if(estimate>options.maxPixels){
   if(targets.size()==1)throw new IllegalStateException('Cell '+targets[0].id+' has an unusually large outline; review it before measuring.')
   boolean horizontal=env.getWidth()>=env.getHeight()
   def sorted=targets.sort{a,b->horizontal?a.cell.getNucleusROI().getCentroidX()<=>b.cell.getNucleusROI().getCentroidX():a.cell.getNucleusROI().getCentroidY()<=>b.cell.getNucleusROI().getCentroidY()}
   int middle=sorted.size().intdiv(2)
   return blockRecords(server,sorted.take(middle),index,roi,indexes,down,px,options,stats)+blockRecords(server,sorted.drop(middle),index,roi,indexes,down,px,options,stats)
  }
  def context=index.query(new Envelope(rect.x,rect.x+rect.width,rect.y,rect.y+rect.height)).sort{it.ordinal}
  def targetIDs=targets*.id as Set
  def block=read(server,rect,down,roi,options,stats),raster=block.raster
  int w=raster.getWidth(),h=raster.getHeight(),n=context.size()
  float[][] channels=new float[3][]
  for(int k=0;k<3;k++)channels[k]=raster.getSamples(0,0,w,h,indexes[k],(float[])null)
  int[] nuclei=paint(context,block,px)
  double umX=pw*(block.sx as double)
  int[] somata=px.expandLabels(nuclei,w,h,Math.max(1,(int)Math.round((options.somaUm as double)/umX)))
  int[][] nl=px.pixelLists(nuclei,n),sl=px.pixelLists(somata,n),bb=px.bboxes(somata,w,h,n)
  double[][] ring=px.ringStats(channels,w,h,nuclei,somata,bb,n,Math.max(1,(int)Math.round((options.ringUm as double)/umX)),[0.25d,0.25d,0.5d] as double[],options.minRing as int)
  double[][] primary=new double[3][]
  primary[0]=px.medianOver(channels[0],nl[0],nl[1],n);primary[1]=px.medianOver(channels[1],nl[0],nl[1],n);primary[2]=px.medianOver(channels[2],sl[0],sl[1],n)
  double[] cx=new double[n],cy=new double[n],cut=new double[n]
  boolean[] bright=new boolean[n],compute=new boolean[n]
  for(int i=0;i<n;i++){
   def nucleus=context[i].cell.getNucleusROI()
   cx[i]=(nucleus.getCentroidX()-rect.x)/(block.sx as double);cy[i]=(nucleus.getCentroidY()-rect.y)/(block.sy as double)
   double excess=primary[0][i]-ring[0][i]
   bright[i]=Double.isFinite(excess)&&excess>0
   cut[i]=bright[i]?ring[0][i]+(options.fraction as double)*excess:Double.NaN
   compute[i]=bright[i]&&(context[i].id in targetIDs)
  }
  double[][] shape=px.shape(px.boxSmooth(channels[0],w,h,options.smooth as int),w,h,nuclei,bright,cx,cy,cut,(options.shapeUm as double)/umX,compute)
  def records=[]
  for(int i=0;i<n;i++)if(context[i].id in targetIDs)
   records<<[id:context[i].id,primary:[primary[0][i],primary[1][i],primary[2][i]],background:[ring[0][i],ring[1][i],ring[2][i]],backgroundMedian:[ring[3][i],ring[4][i],ring[5][i]],elongation:shape[1][i]]
  if(records.size()!=targets.size())throw new IllegalStateException('A target nucleus was lost from its measurement block.')
  records
 }
 static Map measureRegion(project,server,Collection cells,roi,core,Closure progress=null,Map supplied=[:]){
  if(flexibleMode(core))return flexible(project,core).measure(project,server,cells,roi,core,progress,supplied)
  if(cells.isEmpty())return [items:[],stats:[reads:0,maxRasterPixels:0]]
  Class px=ops(project,core)
  def options=recipe()+supplied,stats=[reads:0,maxRasterPixels:0]
  options.tilePixels=Math.max(32,Math.min(512,options.tilePixels as int));options.maxPixels=Math.min(1048576,options.maxPixels as int)
  def names=server.getMetadata().getChannels()*.getName()
  int[] indexes=['DAPI','cFos','mCherry'].collect{names.indexOf(core.channel(it))} as int[]
  if(indexes.any{it<0})throw new IllegalStateException('A configured signal channel is missing.')
  double pw=server.getPixelCalibration().getPixelWidthMicrons()
  double down=Math.max(1d,(options.pixelUm as double)/pw),span=(options.tilePixels as int)*down
  def index=new STRtree(),source=[]
  cells.eachWithIndex{cell,i->def record=[cell:cell,id:cell.getID().toString(),ordinal:i];source<<record;index.insert(cell.getNucleusROI().getGeometry().getEnvelopeInternal(),record)}
  index.build()
  def groups=source.groupBy{r->(int)Math.floor((r.cell.getNucleusROI().getCentroidX()-roi.getBoundsX())/span)+'_'+(int)Math.floor((r.cell.getNucleusROI().getCentroidY()-roi.getBoundsY())/span)}
  progress?.call('Sampling background offset in small patches')
  def sampled=offsets(server,roi,indexes,down,px,options,stats),records=[]
  int number=0
  groups.values().each{targets->
   number++;if(number==1||number%10==0||number==groups.size())progress?.call('Measuring block '+number+'/'+groups.size())
   records.addAll(blockRecords(server,targets,index,roi,indexes,down,px,options,stats))
  }
  if(records.size()!=cells.size()||records*.id.toSet().size()!=cells.size())throw new IllegalStateException('Measurement targets were duplicated or lost.')
  double[] floors=new double[3]
  for(int k=0;k<3;k++){
   def differences=records.collect{it.primary[k]-it.background[k]}.findAll{Double.isFinite(it as double)}.sort()
   double typical=differences?differences[differences.size().intdiv(2)] as double:0d
   floors[k]=Math.max(1d,0.1d*Math.max(0d,typical))
  }
  def canonical=['Custom: DAPI nucleus median','Custom: DAPI local background','Custom: DAPI median - background','Custom: DAPI elongation','Custom: DAPI signal shape radius um','Custom: DAPI signal shape fraction']
  ['DAPI','cFos','mCherry'].each{t->['contrast','contrast offset estimate','contrast denominator floor','background median'].each{suffix->canonical<<'Custom: '+t+' '+suffix}}
  def keys=canonical.collect{core.measurement(it)}
  def items=records.collect{record->
   def numbers=[record.primary[0],record.background[0],record.primary[0]-record.background[0],record.elongation,options.shapeUm,options.fraction]
   for(int k=0;k<3;k++){
    double off=sampled.values[k] as double
    numbers.addAll([(record.primary[k]-off)/Math.max(floors[k],(record.backgroundMedian[k] as double)-off),off,floors[k],record.backgroundMedian[k]])
   }
   def values=[:];keys.eachWithIndex{key,i->double value=numbers[i] as double;values[key]=Double.isFinite(value)?value:-99999d}
   [id:record.id,values:values]
  }
  stats.tiles=groups.size();stats.offsetPatches=sampled.patches
  [items:items,stats:stats,recipe:options,offsets:sampled.values,floors:floors]
 }
 static Map addToCells(project,server,Collection cells,roi,core,Closure progress=null){
  def result=measureRegion(project,server,cells,roi,core,progress),lookup=cells.collectEntries{[(it.getID().toString()):it]},added=0
  result.items.each{item->item.values.each{key,value->if(!lookup[item.id].getMeasurements().containsKey(key)||refreshField(core,lookup[item.id],key)){lookup[item.id].getMeasurements()[key]=value;added++}};stamp(core,lookup[item.id]);lookup[item.id].getMeasurementList().close()}
  [cells:cells.size(),fields:added,stats:result.stats]
 }

 static Map prepare(project,entry,data,core,old,Closure progress=null,Collection requested=null){
  def cfg=core.settings(project),need=required(core),masks=core.masks(data)
  def groups=masks.collectEntries{[(it.key):[]]}
  data.getHierarchy().getCellObjects().each{cell->
   def n=cell.getNucleusROI();if(n==null||n.getImagePlane()!=masks[0].annotation.getROI().getImagePlane())return
   def point=n.getGeometry().getFactory().createPoint(new org.locationtech.jts.geom.Coordinate(n.getCentroidX(),n.getCentroidY()))
   def hit=masks.find{it.geometry.covers(point)};if(hit!=null)groups[hit.key]<<cell
  }
  def targets=groups.findAll{key,cells->(requested==null||key in requested)&&cells.any{cell->needsRefresh(core,cell)||need.any{!cell.getMeasurements().containsKey(it)}}}.keySet().toList()
  if(targets.isEmpty())return [regions:[],message:'All signal measurements are already present.']
  def run=core.statePath(project,'measurement_runs/'+core.stamp()+'_entry_'+entry.getID())
  Files.createDirectories(run)
  boolean changed=data.isChanged()
  try{qupath.lib.io.PathIO.writeImageData(run.resolve('before_live.qpdata'),data)}finally{data.setChanged(changed)}
  String before=fingerprint(data)
  def items=[],statistics=[:]
  targets.eachWithIndex{key,i->
   def roi=masks.find{it.key==key}.annotation.getROI()
   def measured=measureRegion(project,data.getServer(),groups[key],roi,core,{String message->progress?.call(key+' ('+(i+1)+'/'+targets.size()+'): '+message)})
   items.addAll(measured.items);statistics[key]=measured.stats
   core.json(run.resolve('progress.json'),[completedRegions:statistics.keySet(),total:targets.size(),stats:statistics,status:'MEASURING'])
  }
  if(fingerprint(data)!=before)throw new IllegalStateException('The source changed during measurement. No changes merged.')
  core.json(run.resolve('report.json'),[status:'MEASURED_NOT_MERGED',algorithmVersion:2,regions:targets,cells:items.size(),stats:statistics,recipe:recipe(),offsetEstimate:'Low 0.1 percentile from a bounded grid of small patches; regional denominator floor'])
  [regions:targets,items:items,before:before,entryID:entry.getID(),run:run.toString(),statistics:statistics]
 }
 static Map merge(project,entry,data,core,old,Map result){
  if(result.regions.isEmpty())return [cells:0,fields:0]
  if(result.entryID!=entry.getID()||fingerprint(data)!=result.before)throw new IllegalStateException('The source changed; nothing merged.')
  def cells=data.getHierarchy().getCellObjects().collectEntries{[(it.getID().toString()):it]},touched=0,added=0
  result.items.each{item->
   def cell=cells[item.id];if(cell==null)throw new IllegalStateException('A measured cell is missing.')
   int count=0
   item.values.each{key,value->if(!cell.getMeasurements().containsKey(key)||refreshField(core,cell,key)){cell.getMeasurements()[key]=value;count++;added++}}
   if(count>0){stamp(core,cell);cell.getMeasurementList().close();touched++}
  }
  data.setChanged(true);core.backupSave(project,entry,data);project.syncChanges()
  data.getHierarchy().fireHierarchyChangedEvent(this)
  core.json(Path.of(result.run).resolve('merged.json'),[cells:touched,fields:added,algorithmVersion:2,onlyMissingMeasurementsAdded:true,classesAndGeometryPreserved:true])
  [cells:touched,fields:added,run:result.run]
 }
}
return ICHNOSSignalMeasurements
