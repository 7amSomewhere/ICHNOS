
/* Open ICHNOS. Retains draft settings if the preview is already open. */
import javafx.application.Platform
import qupath.lib.gui.QuPathGUI
import java.util.concurrent.FutureTask
import java.util.concurrent.Callable
def app=QuPathGUI.getInstance()
def read=new FutureTask({app.getProject()} as Callable)
if(Platform.isFxApplicationThread())read.run();else Platform.runLater(read)
def project=read.get()
if(project==null)throw new IllegalStateException('Open a QuPath project first.')
new GroovyShell(this.class.classLoader).evaluate(project.getPath().getParent().resolve('scripts/ichnos/AnalysisPreview.groovy').toFile())

// Keep QuPath's automatic script-result logging small.
return null
