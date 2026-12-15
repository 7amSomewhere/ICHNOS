/* Restore ICHNOS marker display groups after starting QuPath. Display only. */
import javafx.application.Platform
import javafx.beans.value.ChangeListener
import qupath.lib.gui.QuPathGUI
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask

def app=QuPathGUI.getInstance()
if(app==null)return null
def task=new FutureTask({
 final String key='ICHNOS_STARTUP_VISIBILITY'
 def properties=app.getStage().getProperties(),previous=properties.get(key)
 if(previous!=null&&previous.version==1&&!previous.closed){previous.request.call();return null}
 previous?.dispose?.call()
 def state=[version:1,closed:false,scheduled:false,lastStatus:'WAITING_FOR_PROJECT',lastError:null]
 def clear={->app.getStage().getProperties().get('ICHNOS_MARKER_VISIBILITY')?.dispose?.call()}
 def ensure={->
  if(state.closed)return
  def project=app.getProject(),data=app.getImageData()
  if(project==null){clear.call();state.lastStatus='NO_PROJECT';return}
  def folder=project.getPath().getParent().resolve('scripts/ichnos')
  if(!['AnalysisCore.groovy','ProjectConfig.groovy','MarkerVisibility.groovy'].every{Files.isRegularFile(folder.resolve(it))}){
   clear.call();state.lastStatus='NOT_AN_ICHNOS_PROJECT';return
  }
  if(data==null||project.getEntry(data)==null){clear.call();state.lastStatus='WAITING_FOR_IMAGE';return}
  try{
   def shell=new GroovyShell(this.class.classLoader)
   def config=shell.evaluate(folder.resolve('ProjectConfig.groovy').toFile())
   def core=shell.evaluate(folder.resolve('AnalysisCore.groovy').toFile())
   core.configure(config.load(project))
   def visibility=shell.evaluate(folder.resolve('MarkerVisibility.groovy').toFile())
   visibility.install(app,core)
   state.lastStatus='ACTIVE';state.lastError=null
  }catch(Exception ex){
   clear.call();state.lastStatus='NOT_READY';state.lastError=ex.toString()
   System.err.println('ICHNOS display groups could not start: '+ex.getMessage())
  }
 }
 def request={->
  if(state.closed||state.scheduled)return
  state.scheduled=true
  Platform.runLater({state.scheduled=false;if(!state.closed)ensure.call()} as Runnable)
 }
 ChangeListener listener={obs,old,value->request.call()} as ChangeListener
 app.projectProperty().addListener(listener)
 app.imageDataProperty().addListener(listener)
 app.viewerProperty().addListener(listener)
 state.request=request
 state.refresh=ensure
 state.dispose={->
  if(state.closed)return
  state.closed=true
  app.projectProperty().removeListener(listener)
  app.imageDataProperty().removeListener(listener)
  app.viewerProperty().removeListener(listener)
 }
 properties.put(key,state)
 ensure.call()
 return null
} as Callable)
if(Platform.isFxApplicationThread())task.run();else Platform.runLater(task)
task.get()
// Avoid logging the internal app state or its cell objects.
return null
