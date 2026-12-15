/** Local Apply orchestration. Exporting or transferring settings is a separate action. */
class ICHNOSCurrentImageActions {
 static void verify(project,entry,data,List rows){
  def actual=project.getEntry(data)
  if(actual==null||actual.getID().toString()!=entry.getID().toString())throw new IllegalStateException('The target image does not match these image data. Reload the current image before applying.')
  def owned=Collections.newSetFromMap(new IdentityHashMap())
  owned.addAll(data.getHierarchy().getCellObjects())
  if(rows.any{!owned.contains(it.cell)})throw new IllegalStateException('Some cells belong to another image. Reload the current image before applying.')
 }
 static Map marker(core,project,entry,data,List rows,Map cfg,Map profile,Map models,String marker,Collection regions,Closure progress=null){
  verify(project,entry,data,rows)
  progress?.call('Checking '+core.label(marker)+' on '+entry.getImageName()+': '+regions.join(', '))
  core.requireMarkers(data,profile,models,[marker],regions)
  progress?.call('Scoring cells on '+entry.getImageName())
  core.score(rows,profile,models)
  progress?.call('Saving '+core.label(marker)+' on '+entry.getImageName())
  def result=core.applyMarker(project,entry,data,rows,cfg,profile,marker,regions)
  result+[scope:'CURRENT_IMAGE',entryID:entry.getID().toString(),image:entry.getImageName()]
 }
 static Map dapi(core,project,entry,data,List rows,Map cfg,Map profile,Map models,Closure progress=null){
  verify(project,entry,data,rows)
  progress?.call('Scoring DAPI on '+entry.getImageName())
  core.score(rows,profile,models)
  progress?.call('Saving DAPI on '+entry.getImageName())
  core.applyDAPI(project,entry,data,rows,cfg,profile)+[scope:'CURRENT_IMAGE',entryID:entry.getID().toString(),image:entry.getImageName()]
 }
 static Map full(core,project,entry,data,List rows,Map cfg,Map profile,Map models,Closure progress=null){
  verify(project,entry,data,rows)
  progress?.call('Checking included channels on '+entry.getImageName())
  core.requireMarkers(data,profile,models)
  progress?.call('Scoring cells on '+entry.getImageName())
  core.score(rows,profile,models)
  progress?.call('Saving analysis on '+entry.getImageName())
  core.apply(project,entry,data,rows,cfg,profile)
  [scope:'CURRENT_IMAGE',entryID:entry.getID().toString(),image:entry.getImageName()]
 }
}
return ICHNOSCurrentImageActions
