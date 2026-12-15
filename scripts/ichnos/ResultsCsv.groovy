import java.nio.file.*

/** A concise side-level statistics table plus the unchanged detailed export. */
class ICHNOSResultsCsv {
 static String label(String text){text.replaceAll(/[^\p{L}\p{N}_-]+/,'_')}
 static List columns(core){
  def headers=['Image','Rat #ID','Section','Region','Hemisphere','Area_um2',label(core.channel('DAPI'))+'_positive',label(core.channel('DAPI'))+'_per_mm2']
  core.markerTargets().each{t->headers.addAll([label(core.channel(t))+'_positive',label(core.channel(t))+'_per_mm2'])}
  if(core.primaryPair().size()>=2)headers<<core.primaryPair().reverse().collect{label(core.channel(it))}.join('_')+'_positive'
  if(headers.unique(false).size()!=headers.size())throw new IllegalStateException('Channel names produce duplicate CSV headings.')
  headers
 }
 static Integer section(Map r){
  if(r.Section!=null&&r.Section.toString())return Integer.valueOf(r.Section.toString())
  def match=(r.Image?:'').toString()=~/(?i)(?:^|[-_\s])S(\d+)(?=$|[-_\s])/
  match.find()?Integer.valueOf(match.group(1)):null
 }
 static List compactRows(core,List source){
  def rows=source.collect{r->
   def out=['Image':r.Image,'Rat #ID':r.AnimalID,'Section':section(r),'Region':r.BrainRegion,'Hemisphere':r.Side,
    'Area_um2':r.AnalysedArea_mm2==null||r.AnalysedArea_mm2==''?null:new BigDecimal(r.AnalysedArea_mm2.toString()).multiply(new BigDecimal('1000000'))]
   String nuclear=label(core.channel('DAPI'))
   out[nuclear+'_positive']=r.DAPI;out[nuclear+'_per_mm2']=r.DAPI_per_mm2
   core.markerTargets().each{t->String name=label(core.channel(t));out[name+'_positive']=r[t];out[name+'_per_mm2']=r[t+'_per_mm2']}
   if(core.primaryPair().size()>=2)out[core.primaryPair().reverse().collect{label(core.channel(it))}.join('_')+'_positive']=r.Double
   out
  }
  def sideOrder=['Left':0,'Right':1,'Single':2]
  rows.sort{a,b->
   a.Region.toString().compareToIgnoreCase(b.Region.toString()) ?:
    core.compareSubjects(a['Rat #ID'].toString(),b['Rat #ID'].toString()) ?:
    ((a.Section?:0) as int)<=>((b.Section?:0) as int) ?:
    a.Image.toString()<=>b.Image.toString() ?:
    (sideOrder.containsKey(a.Hemisphere)?sideOrder[a.Hemisphere]:3)<=>(sideOrder.containsKey(b.Hemisphere)?sideOrder[b.Hemisphere]:3)
  }
 }
 static void stage(core,Path path,List headers,List rows){
  Files.createDirectories(path.getParent())
  Files.newBufferedWriter(path).withCloseable{writer->
   writer.write(headers.collect{core.csv(it)}.join(',')+'\n')
   rows.each{row->writer.write(headers.collect{core.csv(row[it])}.join(',')+'\n')}
  }
 }
 static Map write(core,project,List source){
  def headers=columns(core),rows=compactRows(core,source)
  def rawHeaders=new ArrayList(source[0].keySet()).findAll{key->core.primaryPair().size()>=2||!(key==~ /.*(?:Double|cFos_only|mCherry_only|Negative).*/)}
  def detailHeaders=rawHeaders.collect{core.config.compatibility.legacyExport==true?it.toString():core.exportHeader(it.toString())}
  if(detailHeaders.unique(false).size()!=detailHeaders.size())throw new IllegalStateException('Channel names produce duplicate detailed CSV headings.')
  String filename=core.config.compatibility.legacyExport==true? core.regionDefinitions()*.group.unique().join('_') + '_counts.csv' : 'ICHNOS_counts.csv'
  Path path=core.statePath(project,filename),detail=core.statePath(project,'export_details/'+filename.replace('.csv','_details.csv'))
  Path simpleStage=path.resolveSibling(path.fileName.toString()+'.writing'),detailStage=detail.resolveSibling(detail.fileName.toString()+'.writing')
  def detailedRows=source.collect{r->def out=[:];rawHeaders.eachWithIndex{key,i->out[detailHeaders[i]]=r[key]};out}
  try{
   stage(core,simpleStage,headers,rows);stage(core,detailStage,detailHeaders,detailedRows)
   def existing=[path,detail].findAll{Files.exists(it)}
   if(existing){def backup=core.statePath(project,'report_backups/CSV_'+core.stamp());Files.createDirectories(backup);existing.each{Files.copy(it,backup.resolve(it.fileName))}}
   Files.move(detailStage,detail,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
   Files.move(simpleStage,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
  }finally{Files.deleteIfExists(simpleStage);Files.deleteIfExists(detailStage)}
  [file:path.toString(),detailsFile:detail.toString(),sideRows:rows.size(),animals:source*.AnimalID.unique().size(),status:'DEVELOPMENT_NOT_VALIDATED']
 }
}
return ICHNOSResultsCsv
