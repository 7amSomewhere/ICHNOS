
import javafx.application.Platform
import javafx.animation.KeyFrame
import javafx.animation.Timeline
import javafx.util.Duration
import javafx.beans.property.SimpleStringProperty
import javafx.beans.property.SimpleDoubleProperty
import javafx.beans.binding.Bindings
import javafx.scene.control.Label
import javafx.scene.control.ProgressBar
import javafx.scene.layout.HBox
import javafx.scene.layout.VBox
import javafx.scene.layout.Region
import javafx.scene.layout.Priority
import javafx.geometry.Pos

/** Activity indicator, deliberately indeterminate when work units are unknown. */
class ICHNOSOperationProgress {
 final state=new SimpleStringProperty('READY')
 final message=new SimpleStringProperty('No analysis is running.')
 final elapsed=new SimpleStringProperty('')
 final progress=new SimpleDoubleProperty(0d)
 long startedNanos=0L
 volatile long generation=0L
 boolean disposed=false
 final Timeline timer
 ICHNOSOperationProgress(){
  timer=new Timeline(new KeyFrame(Duration.seconds(1d),{event->tick()} as javafx.event.EventHandler))
  timer.setCycleCount(Timeline.INDEFINITE)
 }
 static def create(){new ICHNOSOperationProgress()}
 static String duration(long nanos){
  long seconds=Math.max(0L,nanos.intdiv(1000000000L))
  String.format(java.util.Locale.ROOT,'%02d:%02d',seconds.intdiv(60L),seconds%60L)
 }
 void tick(){if(startedNanos>0L)elapsed.set(duration(System.nanoTime()-startedNanos))}
 void start(String detail){
  if(disposed)return
  generation++;startedNanos=System.nanoTime()
  state.set('RUNNING');message.set(detail);progress.set(-1d);tick();timer.playFromStart()
 }
 void report(String detail){
  long run=generation
  def update={if(!disposed&&run==generation&&state.get()=='RUNNING')message.set(detail)}
  if(Platform.isFxApplicationThread())update.call();else Platform.runLater(update as Runnable)
 }
 void complete(){
  if(disposed)return
  tick();timer.stop();state.set('COMPLETE');message.set('Finished. Your controls are available again.');progress.set(1d)
 }
 void fail(String detail){
  if(disposed)return
  if(state.get()=='RUNNING')tick();else{startedNanos=0L;elapsed.set('')}
  timer.stop();state.set('FAILED');message.set(detail?:'The operation stopped. See the message below.');progress.set(0d)
 }
 void dispose(){disposed=true;generation++;timer.stop()}
 VBox view(){
  def badge=new Label(),detail=new Label(),time=new Label(),bar=new ProgressBar()
  badge.textProperty().bind(state);detail.textProperty().bind(message);time.textProperty().bind(elapsed)
  badge.getStyleClass().add('operation-state');detail.getStyleClass().add('operation-detail');time.getStyleClass().add('operation-time')
  badge.styleProperty().bind(Bindings.when(state.isEqualTo('COMPLETE')).then('-fx-text-fill: #82cfaa;').otherwise(Bindings.when(state.isEqualTo('FAILED')).then('-fx-text-fill: #f0a198;').otherwise('-fx-text-fill: #df9bc7;')))
  detail.setWrapText(true);detail.setMaxWidth(Double.MAX_VALUE);HBox.setHgrow(detail,Priority.ALWAYS)
  badge.setMinWidth(82d);time.setMinWidth(45d);time.setAlignment(Pos.CENTER_RIGHT)
  def row=new HBox(12d,badge,detail,time);row.setAlignment(Pos.CENTER_LEFT)
  bar.progressProperty().bind(progress);bar.setMaxWidth(Double.MAX_VALUE);bar.getStyleClass().add('operation-progress')
  bar.styleProperty().bind(Bindings.when(state.isEqualTo('COMPLETE')).then('-fx-accent: #72b995;').otherwise(Bindings.when(state.isEqualTo('FAILED')).then('-fx-accent: #d68a83;').otherwise('-fx-accent: #bf72a4;')))
  bar.accessibleTextProperty().bind(Bindings.concat(state,' — ',message,'; elapsed ',elapsed))
  def box=new VBox(7d,row,bar);box.getStyleClass().add('operation-status')
  box.getProperties().put('ICHNOSProgress',[controller:this,bar:bar,badge:badge,detail:detail,time:time])
  box
 }
}
return ICHNOSOperationProgress
