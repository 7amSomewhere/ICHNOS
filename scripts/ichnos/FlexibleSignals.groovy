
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

class ICHNOSFlexibleSignals {
 static Class pixelOps
 static synchronized Class ops(project,core){
  if(pixelOps==null)pixelOps=new GroovyShell(core.getClassLoader()).evaluate(project.getPath().getParent().resolve('scripts/ichnos/PixelOps.groovy').toFile())
  pixelOps
 }
 // Kept for compatibility: preparation now adds signal fields after its original workflow.
 static String augment(String source){source}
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
 static List fields(core){core.TARGETS.collectMany{t->['local background','median - background','contrast','elongation','edge drop','soma median'].collect{'Custom: '+core.channel(t)+' '+it}}}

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
  def parts=indexes.collect{[]}
  for(int y=0;y<ny;y++)for(int x=0;x<nx;x++){
   int rw=Math.min(span,rect.width),rh=Math.min(span,rect.height)
   int rx=(int)Math.round(rect.x+(x+0.5d)*rect.width/nx-rw/2d),ry=(int)Math.round(rect.y+(y+0.5d)*rect.height/ny-rh/2d)
   rx=Math.max(rect.x,Math.min(rect.x+rect.width-rw,rx));ry=Math.max(rect.y,Math.min(rect.y+rect.height-rh,ry))
   def patch=read(server,new Rectangle(rx,ry,rw,rh),down,roi,options,stats),raster=patch.raster
   for(int k=0;k<indexes.length;k++)parts[k]<<raster.getSamples(0,0,raster.getWidth(),raster.getHeight(),indexes[k],(float[])null)
  }
  double[] values=new double[indexes.length]
  for(int k=0;k<indexes.length;k++)values[k]=px.percentilesOf(parts[k],[0.1d] as double[])[0]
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
  def env=new Envelope();targets.each{r->env.expandToInclude(r.cell.ROI.geometry.envelopeInternal);env.expandToInclude(r.cell.nucleusROI.geometry.envelopeInternal)}
  double pw=server.pixelCalibration.pixelWidthMicrons;env.expandBy((options.paddingUm as double)/pw)
  def rect=bounds(server,env);long estimate=(long)Math.ceil(rect.width/down)*(long)Math.ceil(rect.height/down)
  if(estimate>options.maxPixels){
   if(targets.size()==1)throw new IllegalStateException('A cell has an unusually large outline; review it before measuring.')
   boolean horizontal=env.width>=env.height;def sorted=targets.sort{a,b->horizontal?a.cell.nucleusROI.centroidX<=>b.cell.nucleusROI.centroidX:a.cell.nucleusROI.centroidY<=>b.cell.nucleusROI.centroidY};int mid=sorted.size().intdiv(2)
   return blockRecords(server,sorted.take(mid),index,roi,indexes,down,px,options,stats)+blockRecords(server,sorted.drop(mid),index,roi,indexes,down,px,options,stats)
  }
  def context=index.query(new Envelope(rect.x,rect.x+rect.width,rect.y,rect.y+rect.height)).sort{it.ordinal},ids=targets*.id as Set
  def block=read(server,rect,down,roi,options,stats),raster=block.raster
  int w=raster.width,h=raster.height,n=context.size(),nc=indexes.length
  float[][] channels=new float[nc][];for(int k=0;k<nc;k++)channels[k]=raster.getSamples(0,0,w,h,indexes[k],(float[])null)
  int[] nuclei=paint(context,block,px);double um=pw*(block.sx as double)
  int[] somata=px.expandLabels(nuclei,w,h,Math.max(1,(int)Math.round((options.somaUm as double)/um)))
  int[][] nl=px.pixelLists(nuclei,n),sl=px.pixelLists(somata,n),bb=px.bboxes(somata,w,h,n)
  double[] pcts=options.compartments.collect{it=='cell'?0.5d:0.25d} as double[]
  double[][] ring=px.ringStats(channels,w,h,nuclei,somata,bb,n,Math.max(1,(int)Math.round((options.ringUm as double)/um)),pcts,options.minRing as int)
  double[][] primary=new double[nc][],soma=new double[nc][],edge=new double[nc][],elongation=new double[nc][]
  double[] cx=context.collect{(it.cell.nucleusROI.centroidX-rect.x)/(block.sx as double)} as double[],cy=context.collect{(it.cell.nucleusROI.centroidY-rect.y)/(block.sy as double)} as double[]
  for(int k=0;k<nc;k++){
   boolean cellBody=options.compartments[k]=='cell';int[][] lists=cellBody?sl:nl;int[] labels=cellBody?somata:nuclei
   primary[k]=px.medianOver(channels[k],lists[0],lists[1],n);soma[k]=px.medianOver(channels[k],sl[0],sl[1],n)
   def shell=px.shellMedian(channels[k],w,h,labels,nuclei,lists[0],lists[1],n,(int)Math.round(0.5d/um),Math.max(1,(int)Math.round(1d/um)))
   double[] cut=new double[n];boolean[] bright=new boolean[n],compute=new boolean[n];edge[k]=new double[n]
   for(int i=0;i<n;i++){
    double excess=primary[k][i]-ring[k][i];bright[i]=Double.isFinite(excess)&&excess>0;cut[i]=bright[i]?ring[k][i]+0.5d*excess:Double.NaN;compute[i]=bright[i]&&(context[i].id in ids)
    edge[k][i]=bright[i]?Math.max(-2d,Math.min(2d,(primary[k][i]-shell[0][i])/excess)):-2d
   }
   elongation[k]=px.shape(px.boxSmooth(channels[k],w,h,options.smooth as int),w,h,labels,bright,cx,cy,cut,(options.shapeUm as double)/um,compute)[1]
  }
  def records=[]
  for(int i=0;i<n;i++)if(context[i].id in ids)records<<[id:context[i].id,primary:(0..<nc).collect{primary[it][i]},soma:(0..<nc).collect{soma[it][i]},background:(0..<nc).collect{ring[it][i]},backgroundMedian:(0..<nc).collect{ring[nc+it][i]},edge:(0..<nc).collect{edge[it][i]},elongation:(0..<nc).collect{elongation[it][i]}]
  records
 }
 static Map measure(project,server,Collection cells,roi,core,Closure progress=null,Map supplied=[:]){
  if(cells.isEmpty())return [items:[],stats:[reads:0,maxRasterPixels:0]]
  Class px=ops(project,core);def options=recipe()+supplied,stats=[reads:0,maxRasterPixels:0]
  options.compartments=core.TARGETS.collect{core.markerCompartment(it)}
  int[] indexes=core.TARGETS.collect{server.metadata.channels*.name.indexOf(core.channel(it))} as int[]
  if(indexes.any{it<0})throw new IllegalStateException('An included analysis channel is missing from the image.')
  double pw=server.pixelCalibration.pixelWidthMicrons,down=Math.max(1d,(options.pixelUm as double)/pw),span=(options.tilePixels as int)*down
  def index=new STRtree(),source=[];cells.eachWithIndex{c,i->def r=[cell:c,id:c.ID.toString(),ordinal:i];source<<r;index.insert(c.nucleusROI.geometry.envelopeInternal,r)};index.build()
  def groups=source.groupBy{r->(int)Math.floor((r.cell.nucleusROI.centroidX-roi.boundsX)/span)+'_'+(int)Math.floor((r.cell.nucleusROI.centroidY-roi.boundsY)/span)}
  progress?.call('Sampling background for '+indexes.length+' analysis channels')
  def sampled=offsets(server,roi,indexes,down,px,options,stats),records=[];int number=0
  groups.values().each{targets->number++;progress?.call('Measuring block '+number+'/'+groups.size());records.addAll(blockRecords(server,targets,index,roi,indexes,down,px,options,stats))}
  if(records.size()!=cells.size()||records*.id.toSet().size()!=cells.size())throw new IllegalStateException('Measurement targets were duplicated or lost.')
  double[] floors=new double[indexes.length]
  for(int k=0;k<indexes.length;k++){def v=records.collect{it.primary[k]-it.background[k]}.findAll{Double.isFinite(it as double)}.sort();floors[k]=Math.max(1d,0.1d*Math.max(0d,v?v[v.size().intdiv(2)] as double:0d))}
  def items=records.collect{record->
   def values=[:]
   core.TARGETS.eachWithIndex{t,k->
    String prefix='Custom: '+core.channel(t)+' ';double off=sampled.values[k] as double
    def fields=['local background':record.background[k],'median - background':record.primary[k]-record.background[k],contrast:(record.primary[k]-off)/Math.max(floors[k],(record.backgroundMedian[k] as double)-off),elongation:record.elongation[k],'edge drop':record.edge[k],'soma median':record.soma[k],'signal region median':record.primary[k],'contrast offset estimate':off,'contrast denominator floor':floors[k],'background median':record.backgroundMedian[k]]
    if(t=='DAPI')fields['nucleus median']=record.primary[k]
    fields.each{key,value->values[prefix+key]=Double.isFinite(value as double)?value:-99999d}
   }
   [id:record.id,values:values]
  }
  stats.tiles=groups.size();stats.offsetPatches=sampled.patches
  [items:items,stats:stats,recipe:options,offsets:sampled.values,floors:floors]
 }

}
return ICHNOSFlexibleSignals
