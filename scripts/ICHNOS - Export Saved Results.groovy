/* Export only images explicitly applied with ICHNOS. */
import qupath.lib.gui.QuPathGUI
import javafx.application.Platform
import java.util.concurrent.FutureTask
import java.util.concurrent.Callable
def app=QuPathGUI.getInstance()
def task=new FutureTask({app.getProject()} as Callable)
if(Platform.isFxApplicationThread())task.run();else Platform.runLater(task)
def project=task.get()
if(project==null)throw new IllegalStateException('Open your ICHNOS project.')
def engine=new GroovyShell(this.class.classLoader).evaluate(project.getPath().getParent().resolve('scripts/ichnos/AnalysisCore.groovy').toFile())
println engine.exportSaved(project)

return null
