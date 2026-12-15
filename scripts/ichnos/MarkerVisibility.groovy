import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.util.function.Predicate
import javafx.beans.value.ChangeListener
import javafx.collections.SetChangeListener
import qupath.lib.gui.prefs.PathPrefs
import qupath.lib.gui.viewer.OverlayOptions
import qupath.lib.gui.viewer.PathObjectPainter
import qupath.lib.gui.viewer.overlays.PathOverlay
import qupath.lib.objects.classes.PathClass
import qupath.lib.regions.ImageRegion

/** Three independent display groups. Draws existing shared ROIs; creates no objects. */
class ICHNOSMarkerVisibility {
 static final String KEY='ICHNOS_MARKER_VISIBILITY'
 static final int VERSION=5
 static Map groups(OverlayOptions o,String a,String b){
  [first:!o.isPathClassHidden(PathClass.fromString('DAPI_QC_count: '+a)),
   second:!o.isPathClassHidden(PathClass.fromString('DAPI_QC_count: '+b)),
   both:!o.isPathClassHidden(PathClass.fromString('DAPI_QC_count: '+a+': '+b))]
 }
 static int sharedColour(OverlayOptions o,String a,String b){
  def g=groups(o,a,b)
  g.first&&!g.second?0xff00ff:g.second&&!g.first?0x00ff00:0xffff00
 }
 static boolean sharedVisible(OverlayOptions o,String a,String b){
  def g=groups(o,a,b);g.first||g.second||g.both
 }
 static boolean isShared(object,String a,String b){
  object.isDetection()&&object.getPathClass()?.toString()=='DAPI_QC_count: '+a+': '+b
 }
 static double outlineWidth(cell,double down){
  if(down>=1d||!PathPrefs.newDetectionRenderingProperty().get()){
   double width=PathPrefs.detectionStrokeThicknessProperty().get()
   return cell.getParent()?.isDetection()?width/2d:width
  }
  PathPrefs.annotationStrokeThicknessProperty().get()*down
 }
 static void paintShared(Graphics2D g,ImageRegion region,double down,data,OverlayOptions o,String a,String b,Predicate base=null){
  if(g==null||region==null||data==null||!o.getShowDetections()||!sharedVisible(o,a,b))return
  def graphics=(Graphics2D)g.create()
  try{
   graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_OFF)
   def colour=new Color(sharedColour(o,a,b))
   def fill=o.getFillDetections()?new Color(colour.red,colour.green,colour.blue,96):null
   String mode=o.getDetectionDisplayMode().toString()
   data.getHierarchy().getAllDetectionsForRegion(region).each{cell->
    if(!isShared(cell,a,b)||(base!=null&&!base.test(cell)))return
    def stroke=PathObjectPainter.getCachedStroke(outlineWidth(cell,down))
    def nucleus=cell.getNucleusROI(),boundary=cell.getROI()
    if(mode=='CENTROIDS'){
     def roi=nucleus?:boundary
     def shape=new Ellipse2D.Double(roi.centroidX-2d*down,roi.centroidY-2d*down,4d*down,4d*down)
     PathObjectPainter.paintShape(shape,graphics,colour,stroke,colour)
    }else{
     def rois=[]
     if(mode=='NUCLEI_ONLY')rois.add(nucleus?:boundary)
     else if(mode=='BOUNDARIES_ONLY')rois.add(boundary)
     else{rois.add(boundary);rois.add(nucleus)}
     rois.findAll{it!=null}.unique().each{roi->PathObjectPainter.paintShape(roi.getShape(),graphics,colour,stroke,fill)}
    }
   }
  }finally{graphics.dispose()}
 }
 static Map bind(OverlayOptions o,String a,String b,Closure redraw={->},Closure active={->true}){
  def state=[closed:false,syncing:false,options:o,markerA:a,markerB:b,basePredicate:o.getShowObjectPredicate()]
  Predicate nativeFilter={object->!isShared(object,a,b)&&(state.basePredicate==null||state.basePredicate.test(object))} as Predicate
  SetChangeListener selected=null;ChangeListener mode=null,predicate=null
  def refresh={->
   if(state.closed||state.syncing)return
   if(!active.call()){state.dispose.call();return}
   int colour=sharedColour(o,a,b)
   def preview=PathClass.fromString('P2_preview_double_positive',colour)
   if(preview.getColor()!=colour)preview.setColor(colour as Integer)
   redraw.call()
  }
  def dispose={->
   if(state.closed)return
   state.closed=true
   if(selected!=null)o.selectedClassesProperty().removeListener(selected)
   if(mode!=null)o.selectedClassVisibilityModeProperty().removeListener(mode)
   if(predicate!=null)o.showObjectPredicateProperty().removeListener(predicate)
   if(o.getShowObjectPredicate().is(nativeFilter))o.setShowObjectPredicate(state.basePredicate as Predicate)
   redraw.call()
  }
  state.dispose=dispose;state.refresh=refresh;state.nativeFilter=nativeFilter
  selected={change->refresh.call()} as SetChangeListener
  mode={obs,old,value->refresh.call()} as ChangeListener
  predicate={obs,old,value->
   if(state.closed||state.syncing||value.is(nativeFilter))return
   state.basePredicate=value;state.syncing=true
   try{o.setShowObjectPredicate(nativeFilter)}finally{state.syncing=false}
   refresh.call()
  } as ChangeListener
  o.selectedClassesProperty().addListener(selected)
  o.selectedClassVisibilityModeProperty().addListener(mode)
  o.showObjectPredicateProperty().addListener(predicate)
  state.syncing=true
  try{o.setShowObjectPredicate(nativeFilter)}finally{state.syncing=false}
  refresh.call();state
 }
 static Map install(app,core){
  if(core.markerTargets()!=['cFos','mCherry'])return new GroovyShell(core.getClassLoader()).evaluate(app.getProject().getPath().getParent().resolve('scripts/ichnos/FlexibleVisibility.groovy').toFile()).install(app,core,ICHNOSMarkerVisibility)
  def viewer=app.getViewer(),o=viewer.getOverlayOptions(),project=app.getProject()
  String path=project.getPath().toAbsolutePath().normalize().toString()
  String a=core.channel('cFos'),b=core.channel('mCherry'),signature=path+'|'+a+'|'+b
  def properties=app.getStage().getProperties(),previous=properties.get(KEY)
  if(previous!=null&&previous.version==VERSION&&previous.signature==signature&&previous.options.is(o)&&!previous.closed){
   previous.refresh.call();return previous
  }
  // Preserve the user's own double-view choice when leaving the old coupled controls.
  def explicit=previous!=null&&previous.version in [1,2]?previous.directDouble:null
  previous?.dispose?.call()
  if(explicit!=null){
   def both=PathClass.fromString('DAPI_QC_count: '+a+': '+b)
   boolean select=o.getSelectedClassVisibilityMode()==OverlayOptions.ClassVisibilityMode.SHOW_SELECTED?explicit:!explicit
   if(select)o.selectedClassesProperty().add(both);else o.selectedClassesProperty().remove(both)
  }
  o.setUseExactSelectedClasses(true)
  def state=bind(o,a,b,{viewer.forceOverlayUpdate();viewer.repaint()},
    {app.getProject()?.getPath()?.toAbsolutePath()?.normalize()?.toString()==path})
  def overlay=({g,region,down,data,complete->
   if(!state.closed)ICHNOSMarkerVisibility.paintShared((Graphics2D)g,(ImageRegion)region,((Number)down).doubleValue(),data,(OverlayOptions)o,(String)a,(String)b,state.basePredicate as Predicate)
  } as PathOverlay)
  viewer.getCustomOverlayLayers().add(overlay)
  ChangeListener imageChanged={obs,old,value->state.refresh.call()} as ChangeListener
  viewer.imageDataProperty().addListener(imageChanged)
  def baseDispose=state.dispose
  state.dispose={->
   baseDispose.call();viewer.getCustomOverlayLayers().remove(overlay)
   viewer.imageDataProperty().removeListener(imageChanged)
  }
  state.version=VERSION;state.signature=signature;state.overlay=overlay
  properties.put(KEY,state);state.refresh.call();state
 }
}
return ICHNOSMarkerVisibility
