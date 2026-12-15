import java.nio.file.*
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.geometry.Insets
import javafx.stage.Stage
import javafx.stage.FileChooser
import qupath.lib.io.GsonTools
import qupath.lib.classifiers.object.ObjectClassifiers

/** Project choices and next-training parameters; neither action applies analysis counts. */
class ICHNOSClassifierOptions {
 static Map defaults(){[maxTrees:50,maxDepth:25,minSampleCount:10,activeVarCount:0,epsilon:0.1d,use1SERule:true,calcImportance:false,seed:42]}
 static Map parameters(Map cfg,String target,int features){
  def p=defaults();p.putAll((cfg.trainingParameters?:[:])[target]?:[:]);validateParameters(p,features);p
 }
 static void validateParameters(Map p,int features){
  [maxTrees:[1,5000],maxDepth:[1,1000],minSampleCount:[1,1000000],activeVarCount:[0,features],seed:[0,2147483647]].each{k,bounds->
   def v=p[k]
   if(!(v instanceof Number)||!Double.isFinite(v.doubleValue())||v.doubleValue()!=Math.rint(v.doubleValue())||v.doubleValue()<bounds[0]||v.doubleValue()>bounds[1])throw new IllegalArgumentException(k+' must be a whole number from '+bounds[0]+' to '+bounds[1]+'.')
  }
  if(!(p.epsilon instanceof Number)||!Double.isFinite(p.epsilon.doubleValue())||p.epsilon<0||p.epsilon>1)throw new IllegalArgumentException('Stopping tolerance must be from 0 to 1.')
  if(!(p.use1SERule instanceof Boolean)||!(p.calcImportance instanceof Boolean))throw new IllegalArgumentException('Choose true or false for the advanced tree settings.')
 }
 static Map policy(Map cfg){
  cfg.dapiClassifier?:[configured:false,mode:cfg.models?.DAPI!=null?'trained':cfg.compatibility?.legacyPreparation==true?'saved':'none',intent:'existing',revision:0]
 }
 static void choose(Map cfg,String mode,String intent,boolean changedModel=false){
  if(!(mode in ['none','saved','trained'])||!(intent in ['none','existing','train']))throw new IllegalArgumentException('Choose a DAPI classifier option.')
  def old=policy(cfg);boolean changed=old.mode!=mode||changedModel||(intent=='train'&&old.intent!='train')||(intent=='existing'&&old.awaitingTraining==true)
  boolean pending=intent=='train'&&(cfg.models.DAPI==null||old.intent!='train'||old.configured!=true||old.awaitingTraining==true)
  cfg.dapiClassifier=[configured:true,mode:mode,intent:intent,awaitingTraining:pending,revision:((old.revision?:0) as int)+(changed?1:0)]
 }
 static Map inspectModel(Path file){
  if(!Files.isRegularFile(file))throw new IllegalArgumentException('Choose an existing classifier JSON file.')
  def raw=GsonTools.getInstance().fromJson(Files.readString(file),Map)
  if(raw.object_classifier_type!='OpenCVMLClassifier'||raw.classifier?.get('class')!='RTrees')throw new IllegalArgumentException('Choose a QuPath Random Trees object classifier.')
  def features=raw.featureExtractor?.measurements
  if(!(features instanceof List)||features.isEmpty()||features.any{!(it instanceof String)})throw new IllegalArgumentException('The classifier must use named object measurements.')
  def model=ObjectClassifiers.readClassifier(file),classes=model.getPathClasses()*.toString()
  if(classes.size()!=2)throw new IllegalArgumentException('Choose a binary real-nucleus / false-detection classifier.')
  def forest=raw.classifier.statmodel.opencv_ml_rtrees
  [features:features,classNames:classes,trainingDetails:forest?.training_params?:[:],trees:forest?.ntrees,raw:raw]
 }
 static Map importModel(project,core,Map cfg,Path source,int positiveIndex){
  def info=inspectModel(source)
  if(!(positiveIndex in [0,1]))throw new IllegalArgumentException('Select the class that means a real nucleus.')
  String relative='classifiers/object_classifiers/ICHNOS_DAPI_imported_'+core.stamp()+'.json'
  def target=project.getPath().getParent().resolve(relative);Files.createDirectories(target.getParent());Files.copy(source,target)
  boolean reference=core.hash(source)=='e47df264ca0dcec030860de9516d90f87279b55cfef1cdc3781ffe2846f16209'
  def report=[target:'DAPI',channel:core.channel('DAPI'),classNames:info.classNames,file:relative,sha256:core.hash(target),features:info.features,positiveClassIndex:positiveIndex,imported:true,sourceName:source.fileName.toString(),parameters:info.trainingDetails,independentlyValidated:false,developmentOnly:true,allowSentinel:reference,trainingDetailsKnown:reference]
  if(reference)report.putAll([nuclei:113,originalReferences:86,derivedVectors:27,sampleCount:3,classes:[positive:83,negative:30],parameters:[maxTrees:100,maxDepth:8,minSampleCount:2]])
  cfg.models.DAPI=report;report
 }
 static String modelDescription(Map cfg,String target){
  def model=cfg.models[target]
  if(target=='DAPI'&&model?.sha256=='e47df264ca0dcec030860de9516d90f87279b55cfef1cdc3781ffe2846f16209')return 'Ichnos base classifier. A small-scale nucleus quality classifier. Training settings used: up to 100 trees, depth 8, minimum samples per node 2.'
  if(model!=null){
   String origin=target=='DAPI'&&(policy(cfg).mode=='none'||policy(cfg).awaitingTraining==true)?'Stored DAPI model (inactive)':model.imported?'Imported Random Trees model':'Trained Random Trees model'
   String labels=model.nuclei!=null?' | '+model.nuclei+' training rows':' | training sample details unavailable'
   if(model.originalReferences!=null)labels+=' ('+model.originalReferences+' original + '+model.derivedVectors+' derived)'
   def parameterLabels=[maxTrees:'maximum trees',maxDepth:'depth',minSampleCount:'minimum samples',activeVarCount:'features per split']
   def used=(model.parameters?:[:]).findAll{k,v->parameterLabels.containsKey(k)}
   if(used.isEmpty()){
    def aliases=[max_depth:'maxDepth',min_sample_count:'minSampleCount',nactive_vars:'activeVarCount']
    (model.parameters?:[:]).each{k,v->if(aliases[k]!=null)used[aliases[k]]=v}
   }
   String params=used?' | settings used: '+used.collect{k,v->parameterLabels[k]+' '+((Number)v).longValue()}.join(', '):''
   return origin+labels+(model.animals?' | animals '+model.animals.join(', '):'')+params
  }
  if(target=='DAPI'&&policy(cfg).mode=='saved')return 'Ichnos base classifier. A small-scale nucleus quality classifier. Training settings used: up to 100 trees, depth 8, minimum samples per node 2.'
  'No '+target+' classifier is currently loaded.'
 }
 static Map choiceControls(project,Map cfg,Stage stage){
  def yes=new ComboBox<String>(),kind=new ComboBox<String>(),existing=new ComboBox<String>(),file=new TextField(),browse=new Button('Choose classifier...'),positive=new ComboBox<String>()
  yes.items.addAll('No','Yes');kind.items.addAll('Train my own','Use an existing classifier')
  def options=[:]
  def baseClassifier=project.getPath().getParent().resolve('models/DAPI_quality_corrected_reference_v4.json')
  boolean registeredBase=cfg.models?.DAPI?.sha256=='e47df264ca0dcec030860de9516d90f87279b55cfef1cdc3781ffe2846f16209'
  if(Files.isRegularFile(baseClassifier)||registeredBase)options['Ichnos base classifier']=registeredBase&&policy(cfg).mode!='saved'?'trained':cfg.compatibility?.legacyPreparation==true?'saved':'base'
  if(cfg.models?.DAPI!=null&&(!registeredBase||options['Ichnos base classifier']!='trained'))options['Current project classifier']='trained'
  options['Choose a classifier file']='file';existing.items.addAll(options.keySet())
  def note=new Label();note.wrapText=true;note.styleClass.add('preview-muted')
  def p=policy(cfg)
  if(p.configured||!cfg.images.isEmpty()||cfg.compatibility?.legacyPreparation==true){
   yes.value=p.mode=='none'?'No':'Yes';kind.value=p.intent=='train'?'Train my own':'Use an existing classifier'
   existing.value=p.mode=='saved'||registeredBase?'Ichnos base classifier':cfg.models.DAPI!=null?'Current project classifier':options.keySet().first()
  }
  def fileControls=new VBox(8,new HBox(10,file,browse),new Label('Class meaning a real nucleus'),positive)
  def existingRow=new VBox(8,new Label('Existing DAPI classifier'),existing,fileControls)
  HBox.setHgrow(file,Priority.ALWAYS)
  def box=new VBox(10,new Label('Would you like to use a DAPI quality classifier?'),yes,new Label('Classifier source'),kind,existingRow,note)
  def refresh={
   boolean use=yes.value=='Yes',own=kind.value=='Train my own',pick=options[existing.value]=='file'
   kind.disable=!use;existingRow.visible=use&&!own;existingRow.managed=use&&!own
   fileControls.visible=use&&!own&&pick;fileControls.managed=use&&!own&&pick
   note.text=yes.value==null?'Choose Yes or No to continue.':!use?'Nuclei are assessed using the included DAPI cutoffs. StarDist detection remains available.':own?'Label real nuclei and false detections, then train your model in Training labels and classifier. Its agreement cutoff stays off until a model is trained.':existing.value=='Ichnos base classifier'?'A small-scale nucleus quality classifier.':options[existing.value]=='trained'?modelDescription(cfg,'DAPI'):'Choose a compatible QuPath Random Trees classifier and identify its real-nucleus class. StarDist is unchanged.'
  }
  yes.setOnAction{refresh.call()};kind.setOnAction{refresh.call()};existing.setOnAction{refresh.call()}
  browse.setOnAction{
   def chooser=new FileChooser();chooser.setTitle('Choose a DAPI quality classifier');chooser.extensionFilters.add(new FileChooser.ExtensionFilter('QuPath object classifier (*.json)','*.json'))
   def selected=chooser.showOpenDialog(stage)
   if(selected!=null)try{def info=inspectModel(selected.toPath());file.text=selected.absolutePath;positive.items.setAll(info.classNames);def inferred=info.classNames.find{it==~/(?i).*(?:count|real|positive|nucleus).*/&&!(it==~/(?i).*(?:ignore|negative|false).*/)};positive.value=inferred;note.text='Loaded classifier description. Select which class means a real nucleus.'}catch(Throwable ex){file.clear();positive.items.clear();note.text=ex.message}
  }
  def commit={core,Map proposed,boolean dryRun=false->
   if(!(yes.value in ['Yes','No']))throw new IllegalArgumentException('Choose whether to use a DAPI classifier.')
   if(yes.value=='No'){if(!dryRun)choose(proposed,'none','none');return}
   if(!(kind.value in ['Train my own','Use an existing classifier']))throw new IllegalArgumentException('Choose Train my own or Use an existing classifier.')
   if(kind.value=='Train my own'){if(!dryRun)choose(proposed,'trained','train');return}
   String source=options[existing.value]
   if(source==null)throw new IllegalArgumentException('Choose an existing DAPI classifier.')
   if(source in ['file','base']){
    def path=source=='base'?baseClassifier:Paths.get(file.text),info=inspectModel(path)
    int index=source=='base'?info.classNames.indexOf('DAPI_count'):info.classNames.indexOf(positive.value)
    if(index<0)throw new IllegalArgumentException('Select the class that means a real nucleus.')
    if(!dryRun){importModel(project,core,proposed,path,index);choose(proposed,'trained','existing',true)}
   }else if(!dryRun)choose(proposed,source,'existing')
  }
  refresh.call()
  [node:box,yes:yes,kind:kind,existing:existing,file:file,browse:browse,positive:positive,note:note,commit:commit,refresh:refresh]
 }
 static Stage openChoice(app,project,core,Map cfg,Closure done=null){
  def stage=new Stage();stage.initOwner(app.stage);stage.title='ICHNOS | DAPI classifier choice'
  def controls=choiceControls(project,cfg,stage),error=new Label();error.wrapText=true
  def title=new Label('Choose how to assess nuclei');title.styleClass.add('preview-card-title')
  def save=new Button(cfg.projectSetupComplete==true?'Save choice and continue':'Next: project setup'),cancel=new Button('Cancel')
  save.styleClass.add('apply-button');cancel.setOnAction{stage.close()}
  save.setOnAction{try{def fresh=core.settings(project);controls.commit.call(core,fresh);def result=core.configApi.save(project,fresh);stage.close();if(done!=null)done.call(result)}catch(Throwable ex){error.text=ex.message?:ex.toString()}}
  def body=new VBox(16,title,controls.node,error,new HBox(12,save,cancel));body.padding=new Insets(24);body.style='-fx-background-color:#101013'
  def scroll=new ScrollPane(body);scroll.fitToWidth=true;scroll.styleClass.add('analysis-preview');def scene=new Scene(scroll,760,540)
  def css=project.path.parent.resolve('scripts/ichnos/Preview.css');if(Files.isRegularFile(css))scene.stylesheets.add(css.toUri().toString())
  ['ChakraPetch-Regular.ttf','ChakraPetch-Bold.ttf'].each{name->def font=project.path.parent.resolve('scripts/ichnos/assets/fonts/'+name);if(Files.isRegularFile(font))Files.newInputStream(font).withCloseable{javafx.scene.text.Font.loadFont(it,14d)}}
  stage.scene=scene;stage.properties.put('ICHNOSClassifierChoice',controls+[save:save,cancel:cancel,error:error]);stage.show();stage
 }
 static Map trainingPanel(Map s,String target){
  def e=s.engine,featureCount=e.FEATURES[target].size(),start=parameters(e.config,target,featureCount),fields=[:],checks=[:]
  def title=new Label('Random Trees settings — next training run');title.styleClass.add('preview-field-label')
  def note=new Label('These settings are saved separately for each channel. Changing them does not alter a loaded classifier or any counts; click Train to build a new model.');note.wrapText=true;note.styleClass.add('preview-muted')
  def grid=new GridPane();grid.hgap=14;grid.vgap=10
  def spec=[
   maxTrees:['Maximum trees','More trees can make votes more stable, but training takes longer. Training may stop earlier at the stopping tolerance.'],
   maxDepth:['Maximum tree depth','Higher allows more detailed rules and can overfit. Lower produces simpler rules.'],
   minSampleCount:['Minimum samples per node','Higher requires more examples before a node can split, giving simpler rules. Lower allows finer splits.'],
   activeVarCount:['Features per split (0 = automatic)','How many measurements each split considers. Zero lets OpenCV choose; the maximum is '+featureCount+'.'],
   epsilon:['Stopping tolerance','Higher can stop training earlier. Zero lets training run up to the maximum number of trees.'],
   seed:['Random seed','Use the same seed, labels and settings for repeatable training in the same software environment.']
  ]
  spec.eachWithIndex{k,item,i->String text=k=='epsilon'?start[k].toString():((Number)start[k]).longValue().toString();def label=new Label(item[0]),field=new TextField(text);field.prefWidth=130;field.maxWidth=160;label.tooltip=new Tooltip(item[1]);field.tooltip=new Tooltip(item[1]);grid.add(label,0,i);grid.add(field,1,i);fields[k]=field}
  [use1SERule:'Use one-standard-error pruning rule',calcImportance:'Calculate feature importance'].each{k,label->def c=new CheckBox(label);c.selected=start[k];checks[k]=c}
  checks.use1SERule.tooltip=new Tooltip('Keeps the OpenCV tree-pruning option used by the existing trainer; it may not affect every Random Trees implementation.')
  checks.calcImportance.tooltip=new Tooltip('Requests measurement-importance estimates during training; it does not change which cells are labelled by the user.')
  def advanced=new TitledPane('Advanced training options',new VBox(8,checks.use1SERule,checks.calcImportance));advanced.expanded=false
  def model=new Label(modelDescription(e.config,target));model.wrapText=true;model.styleClass.add('preview-muted')
  def status=new Label();status.wrapText=true
  def commit={
   def p=[:];fields.each{k,field->String text=field.text.trim();p[k]=k=='epsilon'?Double.parseDouble(text):Long.parseLong(text)};checks.each{k,c->p[k]=c.selected};validateParameters(p,featureCount)
   def cfg=e.settings(s.project);cfg.trainingParameters=cfg.trainingParameters?:[:];cfg.trainingParameters[target]=p;e.configApi.save(s.project,cfg);e.configure(cfg);status.text='Saved for the next '+e.label(target)+' training run. Current model and counts are unchanged.';p
  }
  def save=new Button('Save training settings');save.setOnAction{try{commit.call()}catch(Throwable ex){status.text=ex.message?:ex.toString()}}
  def reset=new Button('Restore training defaults');reset.setOnAction{def p=defaults();fields.each{k,t->t.text=p[k].toString()};checks.each{k,c->c.selected=p[k]};status.text='Defaults shown. Save them or click Train to use them.'}
  def body=new VBox(10,title,note,grid,advanced,new HBox(10,save,reset),status,model)
  [node:body,fields:fields,checks:checks,commit:commit,save:save,reset:reset,status:status,model:model,refresh:{model.text=modelDescription(e.config,target)}]
 }
}
return ICHNOSClassifierOptions

