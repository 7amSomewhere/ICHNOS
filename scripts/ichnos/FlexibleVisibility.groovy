import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.util.function.Predicate
import javafx.beans.value.ChangeListener
import javafx.collections.SetChangeListener
import qupath.lib.gui.viewer.OverlayOptions
import qupath.lib.gui.viewer.PathObjectPainter
import qupath.lib.gui.viewer.overlays.PathOverlay
import qupath.lib.objects.classes.PathClass

/** Display existing accepted cells once, using their independently saved marker states. */
class ICHNOSFlexibleVisibility {
 static final String KEY='ICHNOS_MARKER_VISIBILITY'
 static boolean accepted(cell){cell.isDetection()&&cell.getMetadata().get('P2.dapi.state')=='count'}
 static Integer colour(cell,core,OverlayOptions options){
  def positive=core.markerTargets().findAll{cell.getMetadata().get('P2.'+it+'.state')=='positive'}
  def visible=positive.findAll{!options.isPathClassHidden(PathClass.fromString('DAPI_QC_count: '+core.channel(it)))}
  def pair=core.markerTargets().take(2)
  boolean doublePositive=pair.size()==2&&positive.containsAll(pair)
  boolean doubleVisible=doublePositive&&!options.isPathClassHidden(PathClass.fromString('DAPI_QC_count: '+pair.collect{core.channel(it)}.join(': ')))
  if(doublePositive&&(doubleVisible||visible.containsAll(pair)))return 0xffff00
  if(visible)return core.markerColour(visible.first())
  positive.isEmpty()&&!options.isPathClassHidden(PathClass.fromString('DAPI_QC_count'))?0x33aaff:null
 }
 static void paint(Graphics2D graphics,region,double down,data,OverlayOptions options,core,old,Predicate base){
  if(graphics==null||data==null||!options.showDetections)return
  def g=(Graphics2D)graphics.create()
  try{
   g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_OFF)
   data.hierarchy.getAllDetectionsForRegion(region).each{cell->
    if(!accepted(cell)||(base!=null&&!base.test(cell)))return
    Integer c=colour(cell,core,options);if(c==null)return
    def color=new Color(c),fill=options.fillDetections?new Color(color.red,color.green,color.blue,96):null,stroke=PathObjectPainter.getCachedStroke(old.outlineWidth(cell,down))
    String mode=options.detectionDisplayMode.toString();def nucleus=cell.nucleusROI?:cell.ROI
    if(mode=='CENTROIDS'){def shape=new java.awt.geom.Ellipse2D.Double(nucleus.centroidX-2d*down,nucleus.centroidY-2d*down,4d*down,4d*down);PathObjectPainter.paintShape(shape,g,color,stroke,color)}
    else{def rois=mode=='NUCLEI_ONLY' ? [nucleus] : mode=='BOUNDARIES_ONLY' ? [cell.ROI] : [cell.ROI,nucleus];rois.findAll{it!=null}.unique().each{PathObjectPainter.paintShape(it.shape,g,color,stroke,fill)}}
   }
  }finally{g.dispose()}
 }
 static Map install(app,core,old){
  def viewer=app.viewer,options=viewer.overlayOptions,props=app.stage.properties
  String projectPath=app.project.path.toAbsolutePath().normalize().toString(),signature=projectPath+'|flexible|'+core.markerTargets().collect{core.channel(it)}.join('|')
  def previous=props[KEY]
  if(previous?.signature==signature&&previous.options.is(options)&&!previous.closed){previous.refresh.call();return previous}
  previous?.dispose?.call()
  def state=[closed:false,syncing:false,options:options,signature:signature,basePredicate:options.showObjectPredicate]
  Predicate filter={object->!ICHNOSFlexibleVisibility.accepted(object)&&(state.basePredicate==null||state.basePredicate.test(object))} as Predicate
  def redraw={->viewer.forceOverlayUpdate();viewer.repaint()}
  def overlay=({g,region,down,data,complete->if(!state.closed)ICHNOSFlexibleVisibility.paint((Graphics2D)g,region,((Number)down).doubleValue(),data,options,core,old,state.basePredicate as Predicate)} as PathOverlay)
  SetChangeListener selected={change->redraw.call()} as SetChangeListener
  ChangeListener mode={obs,was,value->redraw.call()} as ChangeListener
  ChangeListener predicate={obs,was,value->if(!state.closed&&!state.syncing&&!value.is(filter)){state.basePredicate=value;state.syncing=true;try{options.showObjectPredicate=filter}finally{state.syncing=false};redraw.call()}} as ChangeListener
  ChangeListener image={obs,was,value->if(app.project?.path?.toAbsolutePath()?.normalize()?.toString()!=projectPath)state.dispose.call();else redraw.call()} as ChangeListener
  state.dispose={->
   if(state.closed)return;state.closed=true
   options.selectedClassesProperty().removeListener(selected);options.selectedClassVisibilityModeProperty().removeListener(mode);options.showObjectPredicateProperty().removeListener(predicate);viewer.imageDataProperty().removeListener(image)
   if(options.showObjectPredicate.is(filter))options.showObjectPredicate=state.basePredicate as Predicate
   viewer.customOverlayLayers.remove(overlay);redraw.call()
  }
  state.refresh=redraw;state.version=6;state.overlay=overlay
  options.selectedClassesProperty().addListener(selected);options.selectedClassVisibilityModeProperty().addListener(mode);options.showObjectPredicateProperty().addListener(predicate);viewer.imageDataProperty().addListener(image)
  state.syncing=true;try{options.showObjectPredicate=filter;options.useExactSelectedClasses=true}finally{state.syncing=false}
  viewer.customOverlayLayers.add(overlay);props[KEY]=state;redraw.call();state
 }
}
return ICHNOSFlexibleVisibility
