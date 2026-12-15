
import java.nio.file.*
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.geometry.Insets
import javafx.stage.Stage
import javafx.stage.FileChooser
import javafx.beans.value.ChangeListener
import javafx.beans.property.SimpleStringProperty
import javafx.scene.control.cell.TextFieldTableCell
import javafx.scene.control.cell.ComboBoxTableCell

class ICHNOSSetup {
 static String projectKey(project){project.getPath().toAbsolutePath().normalize().toString()}
 static Map session(app){
  def props=app.getStage().getProperties(),state=props.get('ICHNOS_PROJECT_SETUP_SESSION')
  if(state==null){state=[confirmed:new LinkedHashSet<String>(),windows:[:]];props.put('ICHNOS_PROJECT_SETUP_SESSION',state)}
  state
 }
 static boolean needsSessionReview(app,project){!session(app).confirmed.contains(projectKey(project))}
 static void confirmSession(app,project){session(app).confirmed.add(projectKey(project))}
 static Stage open(app,project,data,api,Closure complete=null,boolean launchReview=false){
  def session=session(app),projectKey=projectKey(project),previous=session.windows[projectKey]
  if(previous?.isShowing()){previous.toFront();previous.requestFocus();return previous}
  def existing=api.find(project)!=null?api.load(project):null
  def cfg=existing!=null?api.copy(existing):[schemaVersion:4,projectFile:project.getPath().getFileName().toString(),storageFolder:'ichnos',channels:[nuclear:'',anatomicalGuide:'',markers:['','']],regions:[],overlapPolicy:'reject',requiredRegionGroups:[],compatibility:[legacyPreparation:false,legacyExport:false],detector:[method:'stardist',model:'',pixelSize:0.5d,threshold:0.5d,cellExpansion:1d],models:[:],images:[:],selectedImages:[:],heldOutAnimals:[]]
  boolean firstTime=existing==null
  def stage=new Stage();stage.initOwner(app.getStage());stage.setTitle('ICHNOS | Project setup')
  def setupData=data
  def imageChannels={image->image?.getServer()?.getMetadata()?.getChannels()?.collect{it.getName()}?:[]}
  def savedChannels=([cfg.channels.nuclear]+(cfg.channels.markers?:[])+[cfg.channels.anatomicalGuide]).findAll{it}.unique()
  def channels=new ArrayList(imageChannels.call(setupData)?:savedChannels)
  def channelStatus=new Label();channelStatus.wrapText=true;channelStatus.styleClass.add('preview-muted')
  def title=new Label('Project setup');title.setStyle('-fx-font-size:22px;-fx-font-weight:bold')
  def note=new Label('Choose the signals and outlined regions for this QuPath project. Each project keeps its own settings, models and exports.');note.setWrapText(true)
  def nuclear=new ComboBox<String>();nuclear.items.setAll(channels);nuclear.setMaxWidth(Double.MAX_VALUE)
  nuclear.value=cfg.channels.nuclear?:channels.find{it.equalsIgnoreCase('DAPI')}?:channels.find{it.toLowerCase().contains('hoechst')}?:channels.find()
  def markerRows=[],markerBox=new VBox(10),addChannel=new Button('+ Add analysis channel')
  def renumber={->
   markerRows.eachWithIndex{r,i->r.label.text='Channel '+(i+2)}
   def used=[nuclear.value]+markerRows.collect{it.source.value},actual=imageChannels.call(setupData)
   addChannel.disable=false
   channelStatus.text=actual.isEmpty()?'No tissue image is open. Saved project channels are listed; open an image in QuPath to check its channels and save setup.':actual.every{it in used}?'All image channels are assigned. You can add an empty row to rearrange them; each image channel can be included once.':'Channels loaded from the open image. Select which signals to analyse.'
  }
  def addMarker
  addMarker={String name,String compartment,String identity=null->
   def used=markerRows.collect{it.id}
   if(identity==null){identity=(cfg.channelCatalog?:[:]).find{k,v->v.source==name&&!(k in used)}?.key;if(identity!=null)compartment=cfg.channelCatalog[identity].compartment}
   if(identity==null){int next=3;while(('Marker'+next) in used||(cfg.channelCatalog?:[:]).containsKey('Marker'+next))next++;identity='Marker'+next}
   def label=new Label(),source=new ComboBox<String>(),removeChannel=new Button('Remove')
   label.minWidth=90d;source.items.setAll(channels);source.value=name;source.promptText='Choose an image channel';source.maxWidth=Double.MAX_VALUE
   removeChannel.minWidth=85d;removeChannel.prefWidth=85d;source.minWidth=140d
   def row=new HBox(12,label,source,removeChannel);HBox.setHgrow(source,Priority.ALWAYS)
   def record=[id:identity,label:label,source:source,compartment:compartment=='cell'?'cell':'nucleus',remove:removeChannel,node:row];markerRows<<record;markerBox.children.add(row)
   removeChannel.setOnAction{markerRows.remove(record);markerBox.children.remove(row);renumber.call()};source.valueProperty().addListener({obs,was,value->renumber.call()} as javafx.beans.value.ChangeListener);renumber.call()
  }
  def configured=(cfg.channels.markers?:[]).findAll{it}
  if(existing!=null||configured){configured.eachWithIndex{name,i->addMarker.call(name,(cfg.channels.markerCompartments?:[]).size()>i?cfg.channels.markerCompartments[i]:i==0?'nucleus':'cell',cfg.channels.markerIds?cfg.channels.markerIds[i]:i==0?'cFos':i==1?'mCherry':'Marker'+(i+1))}}
  else{channels.findAll{it!=nuclear.value&&!it.toLowerCase().contains('parvalbumin')&&it.toLowerCase()!='pv'}.eachWithIndex{name,i->addMarker.call(name,i==0?'nucleus':'cell',i==0?'cFos':i==1?'mCherry':'Marker'+(i+1))}}
  addChannel.setOnAction{
   def used=[nuclear.value]+markerRows.collect{it.source.value};def next=channels.find{!(it in used)}
   addMarker.call(next,'nucleus')
  }
  nuclear.valueProperty().addListener({obs,was,value->renumber.call()} as javafx.beans.value.ChangeListener)
  def refreshChannels={image->
   setupData=image
   def actual=imageChannels.call(image),choices=actual?:savedChannels
   channels.clear();channels.addAll(choices)
   def selected=nuclear.value;nuclear.items.setAll(channels)
   nuclear.value=selected?:channels.find{it.equalsIgnoreCase('DAPI')}?:channels.find()
   markerRows.each{row->def keep=row.source.value;row.source.items.setAll(channels);row.source.value=keep}
   renumber.call()
  }
  def imageProperty=app.metaClass.respondsTo(app,'imageDataProperty')?app.imageDataProperty():null
  ChangeListener imageListener={obs,old,image->refreshChannels.call(image)} as ChangeListener
  imageProperty?.addListener(imageListener)
  renumber.call()
  def channelNote=new Label('Add only the channels you want to quantify. Other image channels remain available in QuPath for visual guidance. Every added channel gets its own analysis tab and settings.');channelNote.wrapText=true
  def channelBox=new VBox(12,new Label('Channel 1 - Nuclear counterstain'),nuclear,channelNote,channelStatus,markerBox,addChannel)
  def signalNote=new Label('All channels use the same detected cells. Nucleus, cytoplasm and whole-cell intensity controls remain available in the preview.');signalNote.wrapText=true;channelBox.children.add(signalNote)

  def match=new ComboBox<String>();match.getItems().addAll('classification','name');match.setValue(cfg.regions?cfg.regions[0].matchBy:'classification')
  def table=new TableView<Map>();table.setEditable(true);table.setPrefHeight(230)
  def columns=[annotation:'Annotation class / name',group:'Region group',side:'Side']
  columns.each{key,label->
   def column=new TableColumn<Map,String>(label)
   column.setCellValueFactory{new SimpleStringProperty(it.value[key]?.toString()?:'')}
   column.setCellFactory(key=='side'?ComboBoxTableCell.forTableColumn('Left','Right','Single'):TextFieldTableCell.forTableColumn())
   column.setOnEditCommit{event->event.rowValue[key]=event.newValue?.trim()}
   column.setPrefWidth(key=='annotation'?300:key=='group'?230:100)
   table.getColumns().add(column)
  }
  def infer={String text->def side=text==~/(?i).*(?:_L|[ -]Left)$/?'Left':text==~/(?i).*(?:_R|[ -]Right)$/?'Right':'Single';[key:text,annotation:text,matchBy:match.getValue(),group:side=='Single'?text:text.replaceFirst(/(?i)(?:_L|_R|[ -]Left|[ -]Right)$/,''),side:side]}
  if(cfg.regions)table.getItems().addAll(cfg.regions.collect{new LinkedHashMap(it)})
  def importRegions=new Button('Use regions from current image'),add=new Button('Add region'),remove=new Button('Remove selected')
  importRegions.setOnAction{
   def names=setupData?.getHierarchy()?.getAnnotationObjects()?.findAll{it.getROI()?.isArea()}?.collect{match.getValue()=='name'?it.getName():it.getPathClass()?.toString()}?.findAll{it&&!it.toLowerCase().contains('artifact')&&!it.toLowerCase().contains('exclude')}?.unique()?:[]
   table.getItems().setAll(names.collect{infer.call(it)})
  }
  add.setOnAction{table.getItems().add([key:'',annotation:'',matchBy:match.getValue(),group:'',side:'Single'])}
  remove.setOnAction{def row=table.getSelectionModel().getSelectedItem();if(row!=null)table.getItems().remove(row)}
  if(existing==null)importRegions.fire()
  def overlap=new ComboBox<String>();overlap.getItems().addAll('reject','priority');overlap.setValue(cfg.overlapPolicy)
  def method=new ComboBox<String>();method.getItems().addAll('stardist','existing');method.setValue(cfg.detector.method)
  def model=new TextField(cfg.detector.model?:''),browse=new Button('Choose model...')
  browse.setOnAction{def chooser=new FileChooser();chooser.setTitle('Choose StarDist .pb model');def f=chooser.showOpenDialog(stage);if(f!=null){def parent=project.getPath().getParent().toAbsolutePath().normalize(),chosen=f.toPath().toAbsolutePath().normalize();model.setText((chosen.startsWith(parent)?parent.relativize(chosen):chosen).toString())}}
  def pixel=new TextField(cfg.detector.pixelSize.toString()),threshold=new TextField(cfg.detector.threshold.toString()),expansion=new TextField(cfg.detector.cellExpansion.toString())
  def grid=new GridPane();grid.setHgap(15);grid.setVgap(10)
  [[label:'Match regions by',node:match],[label:'Overlapping regions',node:overlap]].eachWithIndex{x,i->grid.add(new Label(x.label),0,i);grid.add(x.node,1,i)}
  grid.hgap=15d;grid.vgap=10d
  def matchHelp=new Label('classification: finds outlines by their QuPath class. name: finds them by their annotation name. Use the matching text in the table below.');matchHelp.wrapText=true;matchHelp.styleClass.add('preview-muted')
  def overlapHelp=new Label('reject: stops if outlines overlap. priority: the first region in the table receives shared tissue. Left and right outlines of the same region must not overlap.');overlapHelp.wrapText=true;overlapHelp.styleClass.add('preview-muted')

  def regionNote=new Label('Double-click cells to edit and press Enter after each change. Use the exact annotation class or name; group Left and Right regions together for their mean, or use Single. Priority assigns overlaps to the first listed region.');regionNote.setWrapText(true)
  def detectorBox=new VBox(10,new HBox(10,new Label('Method'),method),new HBox(10,model,browse),new HBox(10,new Label('Pixel size (um)'),pixel,new Label('Threshold'),threshold),new HBox(10,new Label('Cell expansion (um)'),expansion))
  HBox.setHgrow(model,Priority.ALWAYS)

  def detectorPane=new TitledPane('Nucleus preparation',detectorBox);detectorPane.setExpanded(false)
  def locked=existing!=null&&api.locked(existing)
  def lockNote=new Label('You can revise this setup. Existing cutoffs and image-specific settings are retained by channel and region. Removed channels keep their settings for reuse. Changed signals need rechecking; changing the counterstain or detection setup requires updated nucleus preparation.')
  lockNote.setWrapText(true);lockNote.setStyle('-fx-text-fill:#bdcce0')
  // Setup remains editable after analysis; saving handles dependencies and backups.
  def classifierApi=new GroovyShell(ICHNOSSetup.class.classLoader).evaluate(project.getPath().getParent().resolve('scripts/ichnos/ClassifierOptions.groovy').toFile())
  def classifierChoice=classifierApi.choiceControls(project,cfg,stage)
  def classifierPane=new TitledPane('DAPI quality classifier',classifierChoice.node);classifierPane.setExpanded(true)
  def error=new Label();error.setWrapText(true);error.setStyle('-fx-text-fill:#efad8c')
  // Compare only visible form choices. Continuing unchanged never writes settings.
  def formSnapshot={->qupath.lib.io.GsonTools.getInstance().toJson(api.canonical([
   nuclear:nuclear.value,markers:markerRows.collect{[id:it.id,source:it.source.value,compartment:it.compartment]},
   regions:table.items.collect{new LinkedHashMap(it)},match:match.value,overlap:overlap.value,
   detector:[method:method.value,model:model.text,pixel:pixel.text,threshold:threshold.text,expansion:expansion.text],
   classifier:[use:classifierChoice.yes.value,kind:classifierChoice.kind.value,existing:classifierChoice.existing.value,file:classifierChoice.file.text,positive:classifierChoice.positive.value]
  ]))}
  def initialForm=formSnapshot.call()
  def save=new Button(launchReview&&cfg.projectSetupComplete==true?'Continue to preview':firstTime?'Finish setup and open ICHNOS':cfg.projectSetupComplete==true?'Save project setup':'Continue to ICHNOS'),cancel=new Button('Cancel')
  save.getStyleClass().add('apply-button')
  save.setStyle('-fx-font-weight:bold')
  cancel.setOnAction{stage.close()}
  save.setOnAction{
   try{
    def actualChannels=imageChannels.call(setupData)
    if(actualChannels.isEmpty())throw new IllegalStateException('Open a representative tissue image in QuPath. Your choices are preserved and the channel list will refresh automatically.')
    def latest=existing!=null?api.load(project):cfg
    if(existing!=null&&api.structuralSignature(latest)!=api.structuralSignature(existing))throw new IllegalStateException('Project setup changed in another window. Reopen this setup to use the latest choices.')
    if(launchReview&&existing?.projectSetupComplete==true&&formSnapshot.call()==initialForm){
     confirmSession(app,project);stage.close();if(complete!=null)complete.call(latest);return
    }
    def proposed=api.copy(latest)
    proposed.channels=[nuclear:nuclear.value,markers:markerRows.collect{it.source.value},markerIds:markerRows.collect{it.id},markerCompartments:markerRows.collect{it.compartment},anatomicalGuide:cfg.channels.anatomicalGuide?:'']
    proposed.regions=table.getItems().collect{r->[key:r.key?:proposed.regionCatalog?.find{k,v->v.annotation==r.annotation?.trim()}?.key?:r.annotation?.trim(),annotation:r.annotation?.trim(),group:r.group?.trim(),side:r.side?.trim(),matchBy:match.getValue()]}
    proposed.overlapPolicy=overlap.getValue()
    proposed.detector=[method:method.getValue(),model:model.getText().trim(),pixelSize:Double.parseDouble(pixel.getText()),threshold:Double.parseDouble(threshold.getText()),cellExpansion:Double.parseDouble(expansion.getText())]
    if(!actualChannels.containsAll([proposed.channels.nuclear]+proposed.channels.markers))throw new IllegalArgumentException('Choose quantitative channels present in this image.')
    if(proposed.detector.method=='stardist'&&!proposed.compatibility.legacyPreparation){
     def path=project.getPath().getParent().resolve(proposed.detector.model)
     if(!Files.isRegularFile(path))throw new IllegalArgumentException('Choose an existing StarDist model, or use existing nuclei.')
    }
    def engine=new GroovyShell(ICHNOSSetup.class.classLoader).evaluate(project.getPath().getParent().resolve('scripts/ichnos/AnalysisCore.groovy').toFile());engine.configure(proposed)
    classifierChoice.commit.call(engine,proposed)
    proposed.projectSetupComplete=true
    def result=api.save(project,proposed);confirmSession(app,project);stage.close();if(complete!=null)complete.call(result)
   }catch(Throwable ex){error.setText(ex.getMessage()?:ex.toString())}
  }
  def content=new VBox(15,title,note,channelBox,grid,matchHelp,overlapHelp,new Separator(),new Label('Analysis regions'),regionNote,table,new HBox(10,importRegions,add,remove),detectorPane,classifierPane,lockNote,error,new HBox(12,save,cancel))
  content.setPadding(new Insets(22));def scroll=new ScrollPane(content);scroll.setFitToWidth(true)
  
  ['ChakraPetch-Regular.ttf','ChakraPetch-Bold.ttf'].each{name->
   def file=project.getPath().getParent().resolve('scripts/ichnos/assets/fonts/'+name)
   if(Files.isRegularFile(file))Files.newInputStream(file).withCloseable{javafx.scene.text.Font.loadFont(it,14d)}
  }
  def pageHost=new StackPane(scroll)
  def introFile=project.getPath().getParent().resolve('scripts/ichnos/StartupIntro.groovy')
  def setupIntro=[root:pageHost,shown:false,playing:false,play:{->},finish:{->}]
  if(Files.isRegularFile(introFile))setupIntro=new GroovyShell(ICHNOSSetup.class.classLoader).evaluate(introFile.toFile()).wrap(pageHost,app.getStage(),project.getPath().getParent().resolve('scripts/ichnos/assets/ichnos-logo.png'))
  stage.properties.put('ICHNOSIntro',setupIntro)
  stage.setOnHidden{setupIntro.finish.call();imageProperty?.removeListener(imageListener);if(session.windows[projectKey]?.is(stage))session.windows.remove(projectKey)}
  def setupScene=new Scene(setupIntro.root,800,830);scroll.getStyleClass().add('analysis-preview');scroll.getStyleClass().add('setup-root');content.setStyle('-fx-background-color:#101013')
  def sourceCss=project.getPath().getParent().resolve('scripts/ichnos/Preview.css')
  if(Files.isRegularFile(sourceCss)){def copy=Files.createTempFile('ichnos-setup-','.css');Files.copy(sourceCss,copy,StandardCopyOption.REPLACE_EXISTING);copy.toFile().deleteOnExit();setupScene.getStylesheets().add(copy.toUri().toString())}
  def controls=[nuclear:nuclear,markerRows:markerRows,addChannel:addChannel,channelBox:channelBox,regions:table,method:method,save:save,error:error,locked:false,hasAnalysis:locked,classifier:classifierChoice,firstTime:firstTime,step:firstTime?1:2,cancel:cancel,channelStatus:channelStatus,refreshChannels:refreshChannels,addMarker:addMarker,match:match,overlap:overlap,detectorFields:[model:model,pixel:pixel,threshold:threshold,expansion:expansion]]
  stage.getProperties().put('ICHNOSSetup',controls)
  if(firstTime){
   // Keep one set of live controls across both pages; no draft is written on Next.
   content.getChildren().remove(classifierPane);classifierPane.setContent(null)
   title.setText('Step 2 of 2: channels and analysis regions')
   def intro=new Label('Step 1 of 2: DAPI classifier');intro.getStyleClass().add('preview-card-title')
   def explanation=new Label('Choose how to assess nuclei. Next, choose the image channels and the analysis regions for this project.');explanation.setWrapText(true)
   def next=new Button('Next: channels and regions'),back=new Button('Back: classifier')
   next.getStyleClass().add('apply-button')
   def firstError=new Label();firstError.setWrapText(true);firstError.setStyle('-fx-text-fill:#efad8c')
   def firstCancel=new Button('Cancel');firstCancel.setOnAction{stage.close()}
   def firstBody=new VBox(16,intro,explanation,classifierChoice.node,firstError,new HBox(12,next,firstCancel));firstBody.setPadding(new Insets(22));firstBody.setStyle('-fx-background-color:#101013')
   def firstScroll=new ScrollPane(firstBody);firstScroll.setFitToWidth(true);firstScroll.getStyleClass().addAll('analysis-preview','setup-root')
   ((HBox)content.getChildren().last()).getChildren().add(0,back)
   next.setOnAction{
    try{classifierChoice.commit.call(null,cfg,true);firstError.setText('');pageHost.children.setAll(scroll);controls.step=2;stage.setTitle('ICHNOS | Project setup');stage.setHeight(870d);stage.centerOnScreen()}
    catch(Throwable ex){firstError.setText(ex.getMessage()?:ex.toString())}
   }
   back.setOnAction{pageHost.children.setAll(firstScroll);controls.step=1;stage.setTitle('ICHNOS | Classifier choice');stage.setHeight(570d);stage.centerOnScreen()}
   controls.next=next;controls.back=back;controls.firstError=firstError;controls.firstScroll=firstScroll;controls.mappingScroll=scroll;controls.firstCancel=firstCancel
   pageHost.children.setAll(firstScroll);stage.setTitle('ICHNOS | Classifier choice');stage.setHeight(570d)
  }else if(cfg.projectSetupComplete!=true){
   title.setText('Confirm channels and analysis regions')
   classifierPane.setExpanded(false)
  }
  session.windows[projectKey]=stage
  stage.setScene(setupScene);stage.show();stage.toFront();stage.requestFocus();setupIntro.play.call();stage

 }
}
return ICHNOSSetup
