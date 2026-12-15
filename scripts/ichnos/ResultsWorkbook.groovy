import java.nio.file.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.zip.*
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.*
import qupath.lib.io.GsonTools

/** Refresh only the input cells of the formula workbook authored in the supplied template. */
class ICHNOSResultsWorkbook {
 static final String NS='http://schemas.openxmlformats.org/spreadsheetml/2006/main'
 static Document xml(byte[] bytes){
  def f=DocumentBuilderFactory.newInstance();f.setNamespaceAware(true)
  f.setFeature('http://apache.org/xml/features/disallow-doctype-decl',true)
  f.setFeature('http://xml.org/sax/features/external-general-entities',false)
  f.setFeature('http://xml.org/sax/features/external-parameter-entities',false)
  f.newDocumentBuilder().parse(new ByteArrayInputStream(bytes))
 }
 static byte[] bytes(Document d){
  def b=new ByteArrayOutputStream(),t=TransformerFactory.newInstance().newTransformer()
  t.setOutputProperty('encoding','UTF-8');t.transform(new DOMSource(d),new StreamResult(b));b.toByteArray()
 }
 static Map parts(Path p){
  def out=[:];new ZipFile(p.toFile()).withCloseable{z->z.entries().each{e->if(!e.directory)out[e.name]=z.getInputStream(e).withCloseable{it.bytes}}};out
 }
 static List shared(Map p){
  if(!p['xl/sharedStrings.xml'])return []
  def n=xml(p['xl/sharedStrings.xml']).getElementsByTagNameNS(NS,'si');(0..<n.length).collect{n.item(it).textContent}
 }
 static Map cells(Document d){
  def n=d.getElementsByTagNameNS(NS,'c');(0..<n.length).collectEntries{Element c=n.item(it);[(c.getAttribute('r')):c]}
 }
 static Object value(Element c,List ss){
  if(c==null)return null
  if(c.getAttribute('t')=='inlineStr')return c.getElementsByTagNameNS(NS,'is').item(0)?.textContent
  def v=c.getElementsByTagNameNS(NS,'v').item(0)?.textContent
  if(v==null)return null
  if(c.getAttribute('t')=='s')return ss[v.toInteger()]
  if(c.getAttribute('t') in ['str','e'])return v
  try{return new BigDecimal(v)}catch(Exception ignored){return v}
 }
 static void put(Document d,Map cache,String address,Object v){
  Element c=cache[address]
  if(c==null){
   def rowNumber=address.replaceAll(/[A-Z]+/,'')
   def rows=d.getElementsByTagNameNS(NS,'row');Element row=(0..<rows.length).collect{rows.item(it)}.find{it.getAttribute('r')==rowNumber}
   if(row==null)throw new IllegalStateException('Missing template row '+rowNumber)
   c=d.createElementNS(NS,'c');c.setAttribute('r',address);row.appendChild(c);cache[address]=c
  }
  if(c.getElementsByTagNameNS(NS,'f').length)throw new IllegalStateException('Refusing to replace a formula input: '+address)
  while(c.hasChildNodes())c.removeChild(c.getFirstChild())
  c.removeAttribute('t')
  if(v==null||v=='')return
  if(v instanceof Number){
   if(!Double.isFinite(v.doubleValue()))throw new IllegalArgumentException('Non-finite count at '+address)
   def x=d.createElementNS(NS,'v');x.textContent=v.toString();c.appendChild(x)
  }else{
   c.setAttribute('t','inlineStr');def i=d.createElementNS(NS,'is'),t=d.createElementNS(NS,'t')
   t.setAttributeNS('http://www.w3.org/XML/1998/namespace','xml:space','preserve');t.textContent=v.toString();i.appendChild(t);c.appendChild(i)
  }
 }
 static Object number(v){v==null||v==''?null:v instanceof Number?v:new BigDecimal(v.toString())}
 static Map export(project,core,List source,Map cfg){
  Path folder=core.statePath(project,'report_template'),template=folder.resolve('ICHNOS_results_template.xlsx'),layout=folder.resolve('statistics_layout.json')
  if(!Files.exists(template)||!Files.exists(layout))return [status:'NO_WORKBOOK_TEMPLATE']
  Map binding=GsonTools.getInstance().fromJson(Files.readString(layout),Map)
  Path output=core.statePath(project,'ICHNOS_results.xlsx')
  def p=parts(template),d=xml(p[binding.rawSheet]),c=cells(d)
  if(value(c.Z2,shared(p))!=binding.marker)throw new IllegalStateException('The results template has the wrong layout version.')
  def selected=[:]
  cfg.selectedImages.each{animal,id->def e=project.getImageList().find{it.getID().toString()==id.toString()};if(e!=null)selected[animal.toString()]=e}
  if((selected.keySet() as Set)!=(binding.metadata*.animal as Set))throw new IllegalStateException('The animal list changed. Regenerate the report template before using this layout.')
  if((core.regionDefinitions()*.group.unique() as Set)!=(binding.rows*.group.unique() as Set))throw new IllegalStateException('Region groups changed. Regenerate the results template.')
  // Preserve manually maintained animal metadata and explicit review decisions by animal ID.
  if(Files.exists(output)){
   def prior=parts(output),priorDoc=xml(prior[binding.rawSheet]),pc=cells(priorDoc),ss=shared(prior)
   if(value(pc.Z2,ss)!=binding.marker)throw new IllegalStateException('The existing results workbook has a different layout; it was not overwritten.')
   def byAnimal=[:]
   binding.metadata.each{b->int row=((Number)b.row).intValue();def id=value(pc['Z'+row],ss)?.toString();if(id)byAnimal[id]=['AA','AB','AC','AF'].collectEntries{column->[(column):value(pc[column+row],ss)]}}
   binding.metadata.each{b->int row=((Number)b.row).intValue();if(byAnimal[b.animal])byAnimal[b.animal].each{column,v->put(d,c,column+row,v)}}
  }
  def lookup=source.collectEntries{r->[(r.AnimalID.toString()+'|'+r.BrainRegion+'|'+r.Side):r]}
  binding.rows.each{b->
   int row=((Number)b.row).intValue();def e=selected[b.animal],r=lookup[b.animal+'|'+b.group+'|'+b.side]
   def matcher=e.getImageName()=~/(?i)-S(\d+)/
   def a=number(r?.AnalysedArea_mm2)
   def v=[A:e.getImageName(),B:number(b.animal),C:matcher.find()?matcher.group(1).toInteger():null,D:b.group+'_'+b.side[0],E:a==null?null:a*1000000,F:number(r?.DAPI),H:number(r?.cFos),K:number(r?.mCherry),M:number(r?.Double),R:b.group,S:b.side,T:e.getID().toString(),U:r?.Status?:'NOT_APPLIED',V:number(r?.DAPI_review),W:number(r?.DAPI_ignore),X:number(r?.ArtifactArea_mm2)]
   v.each{column,x->put(d,c,column+row,x)}
  }
  put(d,c,'A4','Exported '+ZonedDateTime.now(ZoneId.of('Europe/Stockholm')).format(DateTimeFormatter.ofPattern('yyyy-MM-dd HH:mm z')))
  p[binding.rawSheet]=bytes(d)
  // Existing formulas stay intact. Excel recalculates all derived values when the file opens.
  p.keySet().findAll{it==~/xl\/worksheets\/sheet\d+\.xml/}.each{name->
   def sheet=xml(p[name]),nodes=sheet.getElementsByTagNameNS(NS,'f')
   for(int i=0;i<nodes.length;i++){
    def parent=nodes.item(i).getParentNode(),vs=parent.getElementsByTagNameNS(NS,'v')
    while(vs.length)parent.removeChild(vs.item(0))
   }
   p[name]=bytes(sheet)
  }
  def book=xml(p['xl/workbook.xml']),calc=book.getElementsByTagNameNS(NS,'calcPr').item(0)
  if(calc==null){calc=book.createElementNS(NS,'calcPr');book.getDocumentElement().appendChild(calc)}
  calc.setAttribute('calcMode','auto');calc.setAttribute('fullCalcOnLoad','1');calc.setAttribute('forceFullCalc','1');p['xl/workbook.xml']=bytes(book)
  def stage=output.resolveSibling(output.fileName.toString()+'.writing')
  String backup=null
  try{
   new ZipOutputStream(Files.newOutputStream(stage)).withCloseable{z->p.each{name,content->z.putNextEntry(new ZipEntry(name));z.write((byte[])content);z.closeEntry()}}
   if(Files.exists(output)){
    def dir=core.statePath(project,'report_backups');Files.createDirectories(dir)
    def b=dir.resolve('ICHNOS_results_'+LocalDateTime.now().format(DateTimeFormatter.ofPattern('yyyyMMdd-HHmmss-SSS'))+'.xlsx')
    Files.copy(output,b);backup=b.toString()
   }
   Files.move(stage,output,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
  }catch(Throwable ex){Files.deleteIfExists(stage);throw ex}
  [file:output.toString(),backup:backup,status:'FORMULAS_RECALCULATE_IN_EXCEL',animals:selected.size()]
 }
}
return new ICHNOSResultsWorkbook()

