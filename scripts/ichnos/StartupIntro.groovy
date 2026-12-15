import java.nio.file.Files
import java.nio.file.Path
import javafx.animation.*
import javafx.util.Duration
import javafx.scene.Node
import javafx.scene.control.Label
import javafx.scene.image.Image
import javafx.scene.image.ImageView
import javafx.scene.layout.*
import javafx.scene.paint.Color
import javafx.scene.effect.*
import javafx.geometry.Pos
import javafx.scene.CacheHint

/** A four-second, replayable intro; no image analysis is started here. */
class ICHNOSStartupIntro {
 static Map wrap(Node content,owner,Path logoFile){
  if(!Files.isRegularFile(logoFile)){
   return [root:content,shown:false,playing:false,finished:true,play:{->},replay:{->},finish:{->}]
  }
  def logo=new ImageView(new Image(logoFile.toUri().toString(),320d,214d,true,true))
  logo.setFitWidth(320d);logo.setFitHeight(214d);logo.setPreserveRatio(true);logo.setSmooth(true)
  logo.setAccessibleText('ICHNOS logo')
  def white=new ColorInput(0d,0d,logo.getLayoutBounds().getWidth(),logo.getLayoutBounds().getHeight(),Color.WHITE)
  def inverted=new Blend(BlendMode.DIFFERENCE,white,null)
  def mono=new ColorAdjust();mono.setSaturation(-1d);mono.setInput(inverted)
  logo.setEffect(mono);logo.setBlendMode(BlendMode.SCREEN);logo.setCache(true);logo.setCacheHint(CacheHint.SPEED)
  def title=new Label('ICHNOS');title.getStyleClass().add('intro-title')
  def caption=new Label('Scientific image analysis');caption.getStyleClass().add('intro-caption')
  def line=new Region();line.setPrefSize(88d,2d);line.setMaxSize(88d,2d);line.getStyleClass().add('intro-line')
  def centre=new VBox(17d,logo,title,line,caption);centre.setAlignment(Pos.CENTER)
  def splash=new BorderPane();splash.setCenter(centre);splash.getStyleClass().add('intro-screen')
  splash.setOpacity(0d);content.setOpacity(0d)
  def root=new StackPane(content,splash);root.setStyle("-fx-background-color: #101013;")
  def state=[root:root,overlay:splash,content:content,shown:true,playing:false,finished:false,animation:null]
  def finish={
   if(state.finished)return
   state.finished=true;state.playing=false
   state.animation?.stop()
   root.getChildren().remove(splash);content.setOpacity(1d)
  }
  def fadeIn=new FadeTransition(Duration.millis(450d),splash);fadeIn.setFromValue(0d);fadeIn.setToValue(1d)
  def hold=new PauseTransition(Duration.millis(3000d))
  def fadeOut=new FadeTransition(Duration.millis(550d),splash);fadeOut.setFromValue(1d);fadeOut.setToValue(0d)
  def reveal=new FadeTransition(Duration.millis(550d),content);reveal.setFromValue(0d);reveal.setToValue(1d)
  def crossfade=new ParallelTransition(fadeOut,reveal)
  def animation=new SequentialTransition(fadeIn,hold,crossfade);state.animation=animation
  animation.setOnFinished{finish.call()}
  state.finish=finish
  state.play={
   if(!state.finished&&!state.playing){state.playing=true;animation.playFromStart()}
  }
  state.replay={
   animation.stop()
   if(!root.getChildren().contains(splash))root.getChildren().add(splash)
   splash.setOpacity(0d);content.setOpacity(0d)
   state.finished=false;state.playing=false
   state.play.call()
  }
  state
 }
}
return ICHNOSStartupIntro
