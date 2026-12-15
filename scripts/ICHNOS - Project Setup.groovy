/* Open ICHNOS project setup without changing detected objects or counts. */
import javafx.application.Platform
import qupath.lib.gui.QuPathGUI
import java.util.concurrent.FutureTask
import java.util.concurrent.Callable
def app=QuPathGUI.getInstance()
def task=new FutureTask({
 def project=app.getProject()
 if(project==null)throw new IllegalStateException('Open a QuPath project first.')
 def base=project.getPath().getParent(),shell=new GroovyShell(this.class.classLoader)
 def api=shell.evaluate(base.resolve('scripts/ichnos/ProjectConfig.groovy').toFile())
 def setup=shell.evaluate(base.resolve('scripts/ichnos/ProjectSetup.groovy').toFile())
 setup.open(app,project,app.getImageData(),api,{cfg->new GroovyShell(this.class.classLoader).evaluate(base.resolve('scripts/ichnos/AnalysisPreview.groovy').toFile())})
} as Callable)
if(Platform.isFxApplicationThread())task.run();else Platform.runLater(task)
task.get()

// Keep automatic script-result logging small.
return null
