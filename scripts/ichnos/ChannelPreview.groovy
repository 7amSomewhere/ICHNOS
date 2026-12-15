

import javafx.beans.value.ChangeListener

import javafx.geometry.Insets

import javafx.scene.Scene

import javafx.scene.control.*

import javafx.scene.layout.*

import javafx.stage.Stage



class ICHNOSChannelPreview {
 static List markerApplyRegions(Map s,String marker){
  def view=s.windows[marker]
  def present=s.engine.regions(s.frame.data).collect{s.engine.regionKey(it)}
  boolean all=view.region.getValue()==ALL_ANNOTATIONS||view.scope.getValue() in ['All annotations on this image','All configured regions']
  if(all)return new ArrayList(present)
  def key=view.region.getValue()
  if(!(key in present))throw new IllegalStateException('Choose an existing annotation on this image.')
  [key]
 }
 static final String ALL_ANNOTATIONS='All annotations'





 static Map sliderDirection(Map mode){

  if(mode.kind=='combined')return [active:false,left:'',right:'',strictSide:null,tooltip:'Choose an individual parameter to adjust its cutoff.']

  boolean strictLeft=mode.direction=='max'

  String gentle=mode.reviewOnly?'fewer flags':'more permissive'

  String strict=mode.reviewOnly?'more flags':'stricter'

  [active:true,strictSide:strictLeft?'left':'right',

   left:'Lower: '+(strictLeft?strict:gentle),right:'Higher: '+(strictLeft?gentle:strict),

   tooltip:mode.reviewOnly?'Brighter magenta flags more cells for review; muted mauve flags fewer. Review flags do not change counts.':'Brighter magenta marks the stricter end; muted mauve marks the more permissive end.']

 }

 static Map guidedSlider(Slider slider){

  slider.getStyleClass().add('directional-slider')

  def left=new Label(),right=new Label(),spacer=new Region()

  [left,right].each{it.getStyleClass().add('slider-direction-label')}

  HBox.setHgrow(spacer,Priority.ALWAYS)

  def captions=new HBox(8,left,spacer,right)

  captions.setAlignment(javafx.geometry.Pos.CENTER_LEFT)

  def box=new VBox(2,slider,captions)

  [slider:slider,left:left,right:right,captions:captions,node:box]

 }

 static void updateSliderGuide(Map guide,Map mode){

  def direction=sliderDirection(mode),slider=guide.slider

  slider.getStyleClass().removeAll('strict-to-left','strict-to-right')

  guide.left.getStyleClass().removeAll('strict-end','permissive-end')

  guide.right.getStyleClass().removeAll('strict-end','permissive-end')

  guide.captions.setVisible(direction.active);guide.captions.setManaged(direction.active)

  guide.left.setText(direction.left);guide.right.setText(direction.right)

  if(direction.active){

   slider.getStyleClass().add(direction.strictSide=='left'?'strict-to-left':'strict-to-right')

   guide.left.getStyleClass().add(direction.strictSide=='left'?'strict-end':'permissive-end')

   guide.right.getStyleClass().add(direction.strictSide=='right'?'strict-end':'permissive-end')

  }

  slider.setTooltip(new Tooltip(direction.tooltip))

 }



 static Map parameterHelp(Map m,String channel,core=null){
  boolean cellBody=core!=null?core.markerCompartment(channel)=='cell':channel=='mCherry'

  String marker=m.target in ['cFos','mCherry']?m.target:channel

  if(m.kind=='combined'){

   if(channel=='DAPI')return [title:'Combined DAPI result',description:'Shows all enabled DAPI quality checks together. A nucleus must pass every enabled cutoff, while manual corrections and artifact exclusions retain priority.']

   if(channel=='Double')return [title:'Combined marker result',description:'Shows accepted DAPI cells that pass both marker rules. Each marker uses its own enabled cutoffs; the classifier checkboxes and sliders are shared with the marker tabs.']

   return [title:marker+' combined result',description:'Shows '+marker+' scoring on accepted DAPI cells. A positive cell must pass every enabled '+marker+' cutoff, including classifier agreement only when selected.']

  }

  if(m.geometryIndex!=null){
   if(m.readOnly==true)return [title:m.commonLabel,description:'This shows the shared DAPI nucleus geometry setting for this region. Change its value or inclusion in the DAPI tab; both marker channels use the same accepted nuclei.']

   int i=m.geometryIndex as int
   def first=['Measures the area of the detected DAPI nucleus in square micrometres.','Measures the area of the detected DAPI nucleus in square micrometres.','Measures how round the detected DAPI nucleus outline is.','Measures how solid the detected DAPI nucleus outline is, with fewer indentations giving a higher value.'][i]
   def change=['Raise the minimum to reject more small outlines; lower it to allow smaller nuclei','Lower the maximum to reject more large outlines; raise it to allow larger nuclei','Raise the minimum to reject more elongated outlines; lower it to allow more shape variation','Raise the minimum to reject more indented outlines; lower it to allow them'][i]
   return [title:m.commonLabel,description:first+' '+change+'; this shared filter is edited only in DAPI and controls nucleus acceptance for all markers.']
  }
  if(m.contrast)return [title:'Contrast minimum',description:'Compares typical '+marker+' brightness in the '+(cellBody?'estimated cell body':'nucleus')+' with surrounding background after an estimated camera-offset correction. Raise the minimum to require clearer contrast; lower it to allow fainter separation.']
  if(m.signalElongation&&marker=='DAPI')return [title:'Maximum signal elongation',description:'Measures how stretched the bright DAPI pattern is around the nucleus, separately from the outline shape. Lower the maximum to reject more stretched patterns when enabled; raise it to allow them.']
  if(m.id=='DAPI_vote_min')return [title:'DAPI classifier agreement',description:'Measures how strongly the DAPI classifier supports a real nucleus. Raise the minimum to require stronger agreement; lower it to accept less certain detections.']

  def dapi=[

   DAPI_0:['Minimum nucleus area','Sets the smallest detected nucleus allowed, measured in square micrometres. Raise it to reject more small objects; lower it to keep smaller nuclei.'],

   DAPI_1:['Maximum nucleus area','Sets the largest nucleus outline allowed. Lower it to reject more large outlines, including possible merged nuclei; raise it to keep larger ones.'],

   DAPI_2:['Minimum circularity','Checks how round the nucleus outline is. Raising it removes more elongated or irregular outlines; lowering it allows more shape variation.'],

   DAPI_3:['Minimum solidity','Measures how solid the outer shape is, with fewer deep indentations giving a higher value. Raise it to reject more indented outlines; lower it to allow them.'],

   DAPI_4:['Minimum DAPI contrast','Compares DAPI brightness inside the nucleus with nearby background. Raise it to require nuclei to stand out more; lower it to allow fainter contrast.'],

   DAPI_5:['Minimum DAPI edge drop','Checks how sharply DAPI brightness falls at the nucleus boundary. Raise it to require a clearer edge; lower it to keep softer-edged detections.']

  ]

  if(dapi.containsKey(m.id))return [title:dapi[m.id][0],description:dapi[m.id][1]]

  if(m.kind=='vote')return [title:marker+' classifier cutoff',description:'Sets how strongly the trained '+marker+' classifier must support a positive cell. Raise it to call fewer cells positive; untick Include in scoring to use your enabled fluorescence cutoffs without a classifier.']

  if(m.id==marker+'_bg')return [title:marker+' above local background',description:'Subtracts nearby background from typical '+marker+' brightness in the '+(cellBody?'estimated cell body':'nucleus')+'. Raise the minimum to require more signal above background; lower it to allow a smaller difference.']

  if(m.id==marker+'_edge_review'){
   String part=cellBody?'an estimated cell-body region':'the counterstain nucleus'
   String guidance=cellBody?'Raising the minimum is stricter and turns more failures orange; real cells with signal extending beyond that estimated boundary may fail too.':'Raising the minimum is stricter: more cells turn orange (fail); blue means passes this check.'
   return [title:marker+' boundary edge drop',description:'Checks how much '+marker+' brightness drops between '+part+' and a thin ring just outside it. '+guidance]
  }

  if(m.id==marker+'_shape_review')return [title:marker+' signal elongation',description:'Measures how long and thin the bright '+marker+' signal pattern is, such as possible fibres. Lower the maximum to reject more stretched patterns when included; raise it to allow them.']

  def match=m.key=~/^(Nucleus|Cytoplasm|Cell): ([^:]+): (Mean|Median)$/

  if(match.matches()){

   String part=match.group(1),stat=match.group(3)

   String where=[Nucleus:'inside the DAPI nucleus',Cytoplasm:'in the estimated cell area around the nucleus',Cell:'in the whole estimated cell region, including the nucleus'][part]

   String description=stat=='Mean'?'Uses the average '+marker+' brightness '+where+'. Raise the minimum to require brighter signal; lower it to allow fainter signal.':'Uses the median '+marker+' brightness '+where+' (the middle value after sorting pixel brightness values). Raise the minimum to require stronger typical signal; lower it to allow fainter signal.'

   return [title:marker+' '+part.toLowerCase()+' '+stat.toLowerCase(),description:description]

  }

  [title:m.name,description:'Shows the selected measurement for each detected cell. '+(m.direction=='max'?'Lowering the maximum is stricter; raising it allows larger values.':'Raising the minimum is stricter; lowering it allows smaller values.')]

 }



 static Map rule(s,Map p,Map m,List rows){

  if(m.kind in ['combined','vote'])return null

  if(p.filters[m.id]==null){

   def values=rows.collect{it.values[m.key]}.findAll{s.engine.validMeasurement(it)}.sort()

   double initial=m.initial!=null?(m.initial as double):(m.direction=='max'&&!values.isEmpty()?(values.last() as double):0d)

   p.filters[m.id]=[measurement:m.key,target:(m.ruleTarget?:m.target),direction:m.direction?:'min',cutoff:initial,active:false,reviewOnly:false]

  }

  p.filters[m.id]

 }

 static Map open(app,Map s){

  def windows=[:],e=s.engine,stage=new Stage(),tabs=new TabPane(),globalButtons=[:]
  def classifierApi=e.classifierOptions(s.project);s.trainingPanels=[:]
  s.beforeTrain={String target->s.trainingPanels[target]?.commit?.call()}
  def allClass=new GroovyShell(ICHNOSChannelPreview.class.getClassLoader()).evaluate(s.project.getPath().getParent().resolve('scripts/ichnos/AllRegions.groovy').toFile())

  ['ChakraPetch-Regular.ttf','ChakraPetch-Bold.ttf'].each{fontName->

   def fontFile=s.project.getPath().getParent().resolve('scripts/ichnos/assets/fonts/'+fontName)

   if(java.nio.file.Files.isRegularFile(fontFile))java.nio.file.Files.newInputStream(fontFile).withCloseable{stream->javafx.scene.text.Font.loadFont(stream,14d)}

  }

  def heading=new Label('ICHNOS'),imageTitle=new Label(),globalStatus=new Label()

  imageTitle.setWrapText(true);imageTitle.getStyleClass().add('preview-muted')

  heading.getStyleClass().add('preview-heading')

  tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE)

  def card={String title,String note,javafx.scene.Node content->

   def label=new Label(title);label.getStyleClass().add('preview-card-title')

   def box=new VBox(10,label)

   if(note){def helper=new Label(note);helper.setWrapText(true);helper.getStyleClass().add('preview-muted');box.getChildren().add(helper)}

   box.getChildren().add(content);box.getStyleClass().add('preview-card');box

  }

  def refresh,activate,closeAll

  def mode={w->s.modeDefinitions.find{it.name==w.metric.getValue()}}

  def rows={w->s.frame.rows.findAll{it.regionKey==w.region.getValue()}}

  def profile={w->e.regionProfile(s.frame.profile,w.region.getValue())}

  def fail={Throwable ex->s.status.setText(ex.getMessage()?:ex.toString())}

  activate={w,boolean showChannels=false->

   if(w.syncing||s.busy||s.closed||s.frame==null)return

   if(w.region.getValue()==ALL_ANNOTATIONS){w.allPanel.activate.call(showChannels);return}
   s.previewAllRegions=false
   def m=mode.call(w);if(m==null)return

   rule(s,profile.call(w),m,rows.call(w))

   s.activeWindow=w.channel;s.activate.call(w.region.getValue(),m.name,w.channel)

   if(showChannels)s.displayChannels.call(w.channel)

  }

  def edit={w,double value->

   if(w.syncing||s.busy||s.closed||s.frame==null)return

   def m=mode.call(w)

   if(m.kind=='combined'||m.readOnly==true)return

   if(!Double.isFinite(value)||(m.bounded&&(value<0||value>1)))throw new IllegalArgumentException('Vote cutoffs must be between 0 and 1. Enter a finite number.')

   def p=profile.call(w)

   if(m.kind=='vote')p[m.target+'Cutoff']=value;else rule(s,p,m,rows.call(w)).cutoff=value

   activate.call(w,false)

  }

  def action={String title,w,String key->

   def b=new Button(e.text(title));w.buttons<<[button:b,key:key]

   b.setOnAction{try{activate.call(w,false);s.actions[key].fire();refresh.call()}catch(Throwable ex){fail.call(ex)}}

   b

  }

  refresh={

   if(s.closed)return

   imageTitle.setText(s.labels.title.getText())

   globalButtons.each{key,button->button.setDisable(s.busy||(s.frame==null&&key!='reload')||s.actions[key].isDisable())}

   def selectedChannel=tabs.getSelectionModel().getSelectedItem()?.getUserData()
   ([applyDAPI:'DAPI',applyCF:'cFos',applyMC:'mCherry',apply:'Double']+e.markerTargets().findAll{!(it in ['cFos','mCherry'])}.collectEntries{[('apply_'+it):it]}).each{key,role->if(globalButtons[key]!=null){boolean visible=selectedChannel==role;globalButtons[key].setVisible(visible);globalButtons[key].setManaged(visible)}}

   windows.values().each{w->

    w.syncing=true

    try{

     def f=s.frame

     w.body.setDisable(s.busy||f==null)

     w.title.setText(s.labels.title.getText());w.counts.setText(s.labels.counts.getText());w.health.setText(s.labels.health.getText());w.labelInfo.setText(s.labels.labelInfo.getText())

     if(f==null)return

     def keys=e.regions(f.data).collect{e.regionKey(it)},old=w.region.getValue()

     def options=new ArrayList([ALL_ANNOTATIONS]);options.addAll(keys)
     w.region.getItems().setAll(options);w.region.setValue(old in options?old:ALL_ANNOTATIONS)
     boolean all=w.region.getValue()==ALL_ANNOTATIONS
     w.singleNodes.each{it.setVisible(!all);it.setManaged(!all)}
     w.allPanel.body.setVisible(all);w.allPanel.body.setManaged(all)
     if(all){
      w.allPanel.refresh.call()
      if(w.allClassifier!=null){
       int enabled=keys.count{e.markerMode(e.regionProfile(f.profile,it),w.channel)=='classifier'}
       boolean mixed=enabled>0&&enabled<keys.size()
       boolean available=f.models[w.channel]!=null
       w.allClassifier.setSelected(available&&enabled==keys.size());w.allClassifier.setIndeterminate(available&&mixed);w.allClassifier.setDisable(!available)
       w.allClassifier.setText(available?'Use classifier for all annotations'+(mixed?' — mixed ('+enabled+'/'+keys.size()+')':''):'No trained classifier — using cutoffs')
       w.allClassifier.setTooltip(new Tooltip('A dash means only some annotations use a classifier. Choose checked or unchecked to set the method for all annotations. Apply checks every annotation before saving.'))
      }
      w.allPaired.each{t,parts->
       def values=keys.collect{e.regionProfile(f.profile,it)[t+'Cutoff'] as double}
       parts.slider.setValue(values.first());parts.use.setSelected(f.models[t]!=null&&keys.every{e.markerMode(e.regionProfile(f.profile,it),t)=='classifier'})
       parts.slider.setDisable(f.models[t]==null);parts.use.setDisable(f.models[t]==null)
       parts.label.setText(e.label(t)+' classifier cutoff'+(values.unique().size()>1?' (mixed until edited)':'')+': '+String.format(java.util.Locale.ROOT,'%.4f',values.first()))
      }
      w.dapiSource.setValue(e.regionProfile(f.profile,keys.first()).dapiVoteSource)
      if(w.lastRegion==null)w.lastRegion=w.region.getValue()
      return
     }
     if(w.lastRegion==null)w.lastRegion=w.region.getValue()

     def p=profile.call(w),m=mode.call(w),rs=rows.call(w)

     w.use.setText(m.readOnly==true?'Shared DAPI setting — edit in DAPI':'Include in scoring')
     if(w.classifierUse!=null){
      boolean available=f.models[w.channel]!=null
      w.classifierUse.setSelected(available&&e.markerMode(p,w.channel)=='classifier');w.classifierUse.setDisable(!available)
      w.classifierUse.setText(available?'Use classifier':'No trained classifier — using cutoffs')
     }
     String statusText=w.channel=='DAPI'?'Shared nucleus geometry is edited only in the DAPI tab. Apply DAPI QC saves nucleus acceptance.':w.channel=='Double'?'Both markers must be positive in the same accepted DAPI cell. No separate classifier is needed.':e.markerMode(p,w.channel)=='classifier'?(f.models[w.channel]!=null?'Classifier plus all included cutoffs.':'Classifier selected but not trained. Train it, or untick Use classifier to use fluorescence cutoffs.'):'Cutoffs only: include at least one intensity, contrast or background-difference cutoff. All included cutoffs must pass.'
     if(w.channel=='DAPI')statusText=e.dapiFilters(p).size()+' included nucleus cutoffs. '+statusText
     else if(w.channel in e.markerTargets())statusText=e.markerFilters(p,w.channel).size()+' included marker cutoffs | '+(e.markerMode(p,w.channel)=='classifier'?'Classifier on':'Classifier off')+'. '+statusText
     w.modelStatus.setText(e.text(statusText))

     updateSliderGuide(w.sliderGuide,m)

     def explanation=parameterHelp(m,w.channel,e);w.parameterTitle.setText(e.text(explanation.title));w.parameterDescription.setText(e.text(explanation.description))

     w.destinations.each{k,c->c.setVisible(k in keys);c.setManaged(k in keys);c.setDisable(k==w.region.getValue());if(k==w.region.getValue())c.setSelected(false)}

     w.copy.setText('Copy '+e.label(w.channel)+' settings from '+e.regionLabel(w.region.getValue()))

     w.copy.setDisable(keys.size()<2||(w.channel=='DAPI'&&e.dapiFilters(p).isEmpty()))

     w.buttons.each{x->x.button.setDisable(s.actions[x.key].isDisable())}

     boolean combined=m.kind=='combined'

     if(w.trainingOptions!=null)w.trainingOptions.refresh.call()
     boolean unavailableVote=(m.kind=='vote'&&m.target in e.markerTargets()&&f.models[m.target]==null)||(m.id=='DAPI_vote_min'&&!e.dapiClassifierAvailable())
     w.slider.setDisable(m.readOnly==true||unavailableVote);w.cutoff.setDisable(m.readOnly==true||unavailableVote);w.use.setDisable(m.readOnly==true||unavailableVote)
     (w.numericNodes?:[]).each{node->node.setVisible(!combined);node.setManaged(!combined)}

     if(!combined){

      def r=rule(s,p,m,rs)

      double value=(m.kind=='vote'?p[m.target+'Cutoff']:r.cutoff) as double

      def vals=rs.collect{it.values[m.key]}.findAll{e.validMeasurement(it)}.sort()

      double min=m.signed?(vals.isEmpty()?-1d:Math.min(-1d,vals.first() as double)):0d

      double max=m.bounded?1d:vals.isEmpty()?100d:Math.max(1d,vals.last() as double)*1.05d

      w.slider.setMin(Math.min(min,value));w.slider.setMax(Math.max(max,value));w.slider.setValue(value)

      if(!w.cutoff.isFocused())w.cutoff.setText(Double.toString(value))

      w.use.setSelected(m.kind=='vote'?e.markerMode(p,m.target)=='classifier':r?.active==true)

      def checks=rs.collect{row->if(m.kind=='vote'){def v=row.values[m.key];return !e.validMeasurement(v)?'missing':(v as double)>value?'pass':'fail'};e.testRule(row,m.id,r).state}.countBy{it}

      boolean unmeasured=!rs.isEmpty()&&rs.every{!it.values.containsKey(m.key)}
      String state=w.use.isSelected()?'Included in combined result':'Preview only; not included'
      if(rs.isEmpty())w.tally.setText('No detected cells in this region.')
      else if(vals.isEmpty()){
       if(m.kind=='vote')w.tally.setText('No classifier votes yet. Train it if you want to include this cutoff; otherwise untick it.')
       else if(unmeasured)w.tally.setText('Not measured yet. Click Update measurements before applying this included cutoff.')
       else w.tally.setText('No valid values here. If included, cells needing this measurement remain unresolved.')
      }else w.tally.setText('This parameter only: '+(checks.pass?:0)+' pass | '+(checks.fail?:0)+' fail | '+(checks.missing?:0)+' missing'+ '\n'+state)
      if(w.measureButton!=null){w.measureButton.getStyleClass().remove('primary-button');if(unmeasured)w.measureButton.getStyleClass().add('primary-button')}
      w.use.setTooltip(new Tooltip('Ticking this adds the cutoff to the combined result. The individual-parameter colours already show its pass/fail.'))

     }else{
      w.use.setSelected(false)
      def accepted=rs.findAll{it.dapi=='count'}
      String combinedText
      if(w.channel=='DAPI')combinedText=rs.count{it.dapi=='count'}+' accepted | '+rs.count{it.dapi=='ignore'}+' excluded | '+rs.count{it.dapi=='review'}+' unresolved'
      else if(w.channel=='Double')combinedText=accepted.count{e.pairPositive(it)}+' double-positive | '+accepted.count{e.pairUnscored(it)}+' unscored'
      else {
       def included=e.markerFilters(p,w.channel).size()
       combinedText=accepted.count{it[w.channel]==true}+' positive | '+accepted.count{it[w.channel]==false}+' negative | '+accepted.count{it[w.channel]==null}+' unscored'
       combinedText+='\nIncluded: '+included+' marker cutoff(s)'+(e.markerMode(p,w.channel)=='classifier'?' + classifier':' | classifier off')
      }
      w.tally.setText('Combined '+e.label(w.channel)+' — '+w.region.getValue()+'\n'+combinedText)
     }

     String legend

     if(combined){

      legend=w.channel=='DAPI'?'Blue: accepted | Dark red: excluded | Yellow: unresolved | Grey: artifact or unconfigured':w.channel=='Double'?'Yellow: both markers | Other colours: one marker | Blue: neither or unscored':w.channel=='cFos'?'Magenta: cFos-positive | Blue: negative or unscored | Dark red: DAPI-excluded':'Green: mCherry-positive | Blue: negative or unscored | Dark red: DAPI-excluded'

     }else if(m.kind=='vote')legend='Blue: passes this cutoff | Orange: fails | Grey: no valid classifier score'


     else legend='Blue: passes this cutoff | Orange: fails | Grey: no measurement | This parameter only'

     if(combined&&w.channel in e.markerTargets().findAll{!(it in ['cFos','mCherry'])})legend='Coloured: '+e.channel(w.channel)+'-positive | Blue: negative or unscored | Dark red: counterstain-excluded'
     w.help.setText(e.text(legend))

     w.dapiSource.setValue(p.dapiVoteSource);w.dapiSource.setDisable(!e.dapiClassifierAvailable()||f.models.DAPI==null);w.heldout.setSelected(s.controls.heldout.isSelected())

     w.paired.each{t,slider->w.pairUse[t].setSelected(f.models[t]!=null&&e.markerMode(p,t)=='classifier');w.pairUse[t].setDisable(f.models[t]==null);slider.setDisable(f.models[t]==null);slider.setValue(p[t+'Cutoff'] as double);w.pairLabels[t].setText(e.label(t)+' classifier cutoff: '+String.format(java.util.Locale.ROOT,'%.4f',p[t+'Cutoff'] as double))}

    }finally{w.syncing=false}

   }

  }

  closeAll={

   if(s.closed)return

   if(s.busy){s.status.setText('Wait until processing finishes before closing.');return}

   try{if(s.frame!=null){if(!s.confirmCloseSettings.call())return;s.saveSettings.call()};s.intro?.finish?.call();s.dispose.call();stage.hide()}catch(Throwable ex){fail.call(ex)}

  }

  e.analysisTabs().eachWithIndex{channel,index->

   def w=[channel:channel,stage:stage,syncing:false,buttons:[],destinations:[:],paired:[:],pairLabels:[:],pairUse:[:]];windows[channel]=w

   w.title=new Label();w.modelStatus=new Label();w.modelStatus.setWrapText(true);w.counts=new Label();w.health=new Label();w.help=new Label();w.tally=new Label();w.labelInfo=new Label()

   [w.title,w.counts,w.health,w.help,w.tally,w.labelInfo].each{it.setWrapText(true)}

   w.region=new ComboBox<String>();w.metric=new ComboBox<String>()
   w.region.setConverter(new javafx.util.StringConverter<String>(){String toString(String key){key==ICHNOSChannelPreview.ALL_ANNOTATIONS?'All annotations on this image':e.regionLabel(key)};String fromString(String value){value}})

   def choices=s.modeDefinitions.findAll{it.target==channel}.sort{it.order?:0};w.allChoices=choices
   w.metric.getItems().setAll(choices*.name);w.metric.setValue(choices.find{it.kind=='combined'}.name)
   def displayName={String value->def m=choices.find{it.name==value};e.text(m?.commonLabel?:value?:'')}

   w.metric.setConverter(new javafx.util.StringConverter<String>(){String toString(String value){displayName.call(value)};String fromString(String value){value}})

   w.metric.setCellFactory{new ListCell<String>(){protected void updateItem(String value,boolean empty){super.updateItem(value,empty);setText(empty?null:displayName.call(value))}}}

   w.metric.setMaxWidth(Double.MAX_VALUE)

   w.slider=new Slider(0d,1d,0.5d);w.cutoff=new TextField();w.use=new CheckBox('Include this cutoff in scoring')

   w.sliderGuide=guidedSlider(w.slider);w.pairGuides=[:]

   w.copy=new Button();w.copyImages=new Button('Apply to other images...');def destinations=new FlowPane(8d,5d)

   e.REGION_KEYS.each{key->def check=new CheckBox(e.regionLabel(key));check.setSelected(true);w.destinations[key]=check;destinations.getChildren().add(check)}



   def view=new Button(e.text('Show '+(channel=='Double'?e.primaryPair().collect{e.channel(it)}.join(' and '):channel)))

   view.setOnAction{activate.call(w,true)}

   w.region.setPrefWidth(180);w.region.setMinWidth(155)

   w.region.getStyleClass().add('region-choice')

   def regionLabel=new Label('EDITING REGION');regionLabel.getStyleClass().add('preview-kicker')

   def spacer=new Region();HBox.setHgrow(spacer,Priority.ALWAYS)

   def measure=action('Update measurements',w,'updateMeasurements');w.measureButton=measure;measure.setTooltip(new Tooltip('Adds missing channel measurements on existing cells in all regions of this image; preserves outlines and saved counts.'))
   def regionBar=new HBox(12,regionLabel,w.region,spacer,measure,view);regionBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT)

   def manualControls=new FlowPane(8d,6d)
   if(channel!='Double'){
    def exclude=new Button(channel=='DAPI'?'Exclude selected nucleus':'Mark selected '+e.label(channel)+'-negative')
    def clearManual=new Button('Clear manual correction')
    exclude.setTooltip(new Tooltip(channel=='DAPI'?'Remove this nucleus from DAPI and all marker counts.':'Keep the nucleus and save this marker as negative for the selected cell.'))
    clearManual.setTooltip(new Tooltip('Restore automated scoring for the selected cell in this channel using the applied settings.'))
    def correct={Boolean positive->
     try{
      def region=w.region.getValue()
      s.correctSelectedCell.call(channel,region==ALL_ANNOTATIONS?null:region,positive,{
       if(tabs.getSelectionModel().getSelectedItem()!=w.tab){
        activate.call(windows[tabs.getSelectionModel().getSelectedItem()?.getUserData()],false)
        return
       }
       boolean all=w.region.getValue()==ALL_ANNOTATIONS
       def resultView=all?w.allPanel:w
       def resultChoices=all?resultView.choices:w.allChoices
       resultView.metric.setValue(resultChoices.find{it.kind=='combined'}.name)
       activate.call(w,false)
      })
     }catch(Exception ex){fail.call(ex)}
    }
    if(channel!='DAPI'){
     def include=new Button('Mark selected '+e.label(channel)+'-positive')
     include.setTooltip(new Tooltip('Save this marker as positive for the selected DAPI cell.'))
     include.setOnAction{correct.call(true)}
     manualControls.getChildren().add(include)
    }
    exclude.setOnAction{correct.call(false)}
    clearManual.setOnAction{correct.call(null)}
    manualControls.getChildren().addAll(exclude,clearManual)
   }else{manualControls.setVisible(false);manualControls.setManaged(false)}

   w.modelStatus.getStyleClass().add('model-status')

   w.metric.setPromptText('Choose a parameter')

   w.cutoff.setPrefWidth(155);w.cutoff.setMaxWidth(190)

   w.slider.setBlockIncrement(0.01d)

   w.tally.getStyleClass().add('preview-tally')

   w.help.getStyleClass().add('preview-muted')

   def adjust=new VBox(13)

   if(channel in e.markerTargets()){
    w.classifierUse=new CheckBox('Use classifier')
    w.classifierUse.setOnAction{if(!w.syncing){e.useClassifier(profile.call(w),channel,w.classifierUse.isSelected());activate.call(w,false)}}
    w.scope=new ComboBox<String>();w.scope.getItems().addAll('Selected annotation','All annotations on this image');w.scope.setValue('Selected annotation')
    adjust.getChildren().add(new HBox(12,w.classifierUse,new Label('Apply to'),w.scope))
   }
   if(channel!='Double'){

    def parameterLabel=new Label('Parameter');parameterLabel.getStyleClass().add('preview-field-label')

    def cutoffLabel=new Label('Cutoff');cutoffLabel.getStyleClass().add('preview-field-label')

    def cutoffRow=new HBox(12,cutoffLabel,w.cutoff);cutoffRow.setAlignment(javafx.geometry.Pos.CENTER_LEFT)

    w.numericNodes=[w.sliderGuide.node,cutoffRow,w.use]
    adjust.getChildren().addAll(parameterLabel,w.metric,w.help,w.tally,w.sliderGuide.node,cutoffRow,w.use)
   }else{

    adjust.getChildren().addAll(w.help,w.tally)

    e.primaryPair().each{t->

     def label=new Label(),slider=new Slider(0d,1d,0.5d);w.pairLabels[t]=label;w.paired[t]=slider

     label.getStyleClass().add('preview-field-label')

     slider.valueProperty().addListener({obs,old,value->if(!w.syncing&&!s.busy&&s.frame!=null){profile.call(w)[t+'Cutoff']=value.doubleValue();activate.call(w,false)}} as ChangeListener)

     def directionGuide=guidedSlider(slider);w.pairGuides[t]=directionGuide;updateSliderGuide(directionGuide,[kind:'vote',target:t])

     def enabled=new CheckBox(e.label(t)+' — Use classifier');w.pairUse[t]=enabled
     enabled.setOnAction{if(!w.syncing){e.useClassifier(profile.call(w),t,enabled.isSelected());activate.call(w,false)}}
     adjust.getChildren().addAll(enabled,label,directionGuide.node)

    }

   }

   def adjustCard=card('Parameter details','Choose a parameter to see its explanation.',adjust)

   w.parameterTitle=adjustCard.getChildren()[0];w.parameterTitle.setWrapText(true)

   w.parameterDescription=adjustCard.getChildren()[1]

   HBox.setHgrow(adjustCard,Priority.ALWAYS);adjustCard.setMinWidth(380);adjustCard.setMaxWidth(Double.MAX_VALUE)

   def destinationList=new VBox(10)

   w.destinations.each{k,check->check.setMnemonicParsing(false);destinationList.getChildren().add(check)}

   w.copy.setMnemonicParsing(false);w.copy.setWrapText(true);w.copy.setMaxWidth(Double.MAX_VALUE)

   w.copy.getStyleClass().add('copy-button')

   w.copy.setTooltip(new Tooltip(e.text(channel=='Double'?'Copies BOTH marker profiles. DAPI stays unchanged.':'Copies only '+channel+' cutoffs and enabled states on this image. Other channels stay unchanged.')))

   w.copyImages.setWrapText(true);w.copyImages.setMaxWidth(Double.MAX_VALUE);w.copyImages.getStyleClass().add('copy-button')

   w.copyImages.setOnAction {
    try {
     activate.call(w, false)
     s.saveSettings.call()
     def transferScript = s.project.getPath().getParent().resolve('scripts/ichnos/ImageTransfer.groovy')
     def transfer = new GroovyShell(ICHNOSChannelPreview.class.getClassLoader()).evaluate(transferScript.toFile())
     boolean allAnnotations = w.region.getValue() == ALL_ANNOTATIONS
     def sourceRegion = allAnnotations ? e.regionKey(e.regions(s.frame.data).first()) : w.region.getValue()
     def transferWindow = transfer.open(app, s, channel, sourceRegion)
     if (allAnnotations) {
      transferWindow.getProperties().get('ICHNOSTransfer').regions.values().each { it.setSelected(true) }
     }
    } catch (Throwable ex) {
     fail.call(ex)
    }
   }

   def copyCard=card('Copy settings',e.text(channel=='Double'?'Copies the first two marker profiles together.':'Copies only '+channel+'. Other channels keep their settings.'),new VBox(15,new Label('Other regions on this image'),destinationList,w.copy,new Separator(),new Label('Other images in this project'),w.copyImages))

   copyCard.setPrefWidth(280);copyCard.setMinWidth(250);copyCard.setMaxWidth(310)

   def mainCards=new HBox(16,adjustCard,copyCard);mainCards.setAlignment(javafx.geometry.Pos.TOP_LEFT)

   w.dapiSource=new ComboBox<String>();w.dapiSource.getItems().addAll('saved','trained')

   w.heldout=new CheckBox('Keep this whole animal out of classifier training')

   def training=new VBox(12)

   if(channel=='Double'){

    training.getChildren().add(new Label(e.text('The combined view uses the first two marker results; each marker can use a classifier or cutoffs only.')))

   }else{

    def labelButtons=new FlowPane(8d,8d,action(channel=='DAPI'?'Label real nucleus':'Label positive',w,'positive'),action(channel=='DAPI'?'Label false detection':'Label negative',w,'negative'),action('Label uncertain',w,'uncertain'),action('Remove labels',w,'remove'))

    def instruction=new Label(e.text('Select detected nuclei in this region, then label '+channel+' examples.'));instruction.setWrapText(true)

    training.getChildren().addAll(instruction,labelButtons,w.labelInfo,new FlowPane(8d,8d,action('Save labels',w,'saveLabels'),action('Train '+channel+' classifier',w,'train')),w.heldout)

    if(channel=='DAPI')training.getChildren().add(action('Import previous DAPI corrections',w,'importDapi'))

   }

   if(channel!='Double'){
    w.trainingOptions=classifierApi.trainingPanel(s,channel);s.trainingPanels[channel]=w.trainingOptions
    training.getChildren().addAll(new Separator(),w.trainingOptions.node)
   }
   def trainingPane=new TitledPane('Training labels and classifier',training);trainingPane.setExpanded(false)

   def utility=new VBox(12)

   if(channel=='DAPI')utility.getChildren().addAll(new HBox(10,new Label('Classifier vote source'),w.dapiSource),action('Prepare missing DAPI regions',w,'prepareDAPI'))

   utility.getChildren().addAll(action('Use this image for this animal',w,'chooseImage'),w.health)

   def advanced=new TitledPane('Preparation and image details',utility);advanced.setExpanded(false)

   def totals=new TitledPane('Combined counts across all regions',w.counts);totals.setExpanded(false)

   [training,utility].each{it.setPadding(new Insets(12))}

   w.body=new VBox(16,regionBar,manualControls,w.modelStatus,mainCards,trainingPane,totals,advanced)

   w.body.setPadding(new Insets(20))
   w.singleNodes=[w.modelStatus,mainCards,trainingPane,totals]
   w.allPanel=allClass.build(s,ICHNOSChannelPreview,channel)
   def unusedScroll=w.allPanel.tab.getContent();unusedScroll.setContent(null);w.allPanel.tab.setContent(null)
   w.allPanel.body.setPadding(Insets.EMPTY)
   w.allPanel.body.getChildren()[0].setVisible(false);w.allPanel.body.getChildren()[0].setManaged(false)
   w.allPanel.body.setVisible(false);w.allPanel.body.setManaged(false)
   w.allPaired=[:]
   if(channel in e.markerTargets()){
    w.allClassifier=new CheckBox('Use classifier for all annotations')
    w.allClassifier.setOnAction{if(!w.syncing&&!s.busy&&s.frame!=null){e.regions(s.frame.data).each{ann->e.useClassifier(e.regionProfile(s.frame.profile,e.regionKey(ann)),channel,w.allClassifier.isSelected())};w.allPanel.activate.call(false)}}
    w.allPanel.body.getChildren().add(1,w.allClassifier)
   }
   if(channel=='Double'){
    e.primaryPair().each{t->
     def label=new Label(),slider=new Slider(0d,1d,0.5d),enabled=new CheckBox(e.label(t)+' — Use classifier for all annotations')
     w.allPaired[t]=[label:label,slider:slider,use:enabled]
     slider.valueProperty().addListener({obs,old,value->if(!w.syncing&&!s.busy&&s.frame!=null){e.regions(s.frame.data).each{ann->e.regionProfile(s.frame.profile,e.regionKey(ann))[t+'Cutoff']=value.doubleValue()};w.allPanel.activate.call(false)}} as ChangeListener)
     enabled.setOnAction{if(!w.syncing&&!s.busy&&s.frame!=null){e.regions(s.frame.data).each{ann->e.useClassifier(e.regionProfile(s.frame.profile,e.regionKey(ann)),t,enabled.isSelected())};w.allPanel.activate.call(false)}}
     def guidance=guidedSlider(slider);updateSliderGuide(guidance,[kind:'vote',target:t])
     w.allPanel.body.getChildren().add(w.allPanel.body.getChildren().size()-1,new VBox(8,enabled,label,guidance.node))
    }
   }
   def globalTransfer=new Button('Apply to other images...');globalTransfer.setWrapText(true);globalTransfer.setMaxWidth(Double.MAX_VALUE);globalTransfer.getStyleClass().add('copy-button');globalTransfer.setOnAction{w.copyImages.fire()}
   w.allPanel.summary.getChildren().addAll(new Separator(),globalTransfer)
   w.body.getChildren().add(1,w.allPanel.body)

   def scroll=new ScrollPane(w.body);scroll.setFitToWidth(true);scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)

   def tab=new Tab(e.tabLabel(channel),scroll);tab.setUserData(channel);w.tab=tab

   def dot=new javafx.scene.shape.Circle(4d,javafx.scene.paint.Color.web(([DAPI:'#68adff',cFos:'#68cfaa',mCherry:'#e59cbd',Double:'#e1c65b'][channel]?:String.format('#%06x',e.markerColour(channel)))))

   tab.setGraphic(dot);tabs.getTabs().add(tab)

   w.region.setOnAction{if(!w.syncing){
    boolean all=w.region.getValue()==ALL_ANNOTATIONS
    if(all){w.allPanel.syncing=true;try{w.allPanel.metric.setValue(channel=='Double'?w.allPanel.choices.find{it.kind=='combined'}.name:w.metric.getValue())}finally{w.allPanel.syncing=false}}
    else if(w.lastRegion==ALL_ANNOTATIONS&&w.allPanel.metric.getValue() in w.metric.getItems()){w.syncing=true;try{w.metric.setValue(w.allPanel.metric.getValue())}finally{w.syncing=false}}
    w.lastRegion=w.region.getValue()
    activate.call(w,false)
    if(!all&&s.frame!=null){def ann=e.regions(s.frame.data).find{e.regionKey(it)==w.region.getValue()};if(ann!=null)s.viewer.setCenterPixelLocation(ann.getROI().getCentroidX(),ann.getROI().getCentroidY())}
   }}

   w.metric.setOnAction{if(!w.syncing)activate.call(w,false)}
   w.slider.valueProperty().addListener({obs,old,value->if(!w.syncing){try{edit.call(w,value.doubleValue())}catch(Throwable ex){fail.call(ex)}}} as ChangeListener)

   w.cutoff.setOnAction{if(mode.call(w).readOnly==true)return;try{edit.call(w,Double.parseDouble(w.cutoff.getText()))}catch(Throwable ex){fail.call(ex)}}

   w.cutoff.focusedProperty().addListener({obs,old,focused->if(!focused&&!w.syncing&&mode.call(w).kind!='combined'&&mode.call(w).readOnly!=true){try{edit.call(w,Double.parseDouble(w.cutoff.getText()))}catch(Throwable ex){fail.call(ex)}}} as ChangeListener)

   w.use.setOnAction{
    if(!w.syncing){
     def m=mode.call(w)
     if(m.kind!='combined'&&m.readOnly!=true){
      boolean enabled=w.use.isSelected()
      if(m.kind=='vote')e.useClassifier(profile.call(w),m.target,enabled)
      else {def r=rule(s,profile.call(w),m,rows.call(w));r.active=enabled;r.reviewOnly=false}
      activate.call(w,false)
      s.status.setText('Cutoff '+(enabled?'included in scoring.':'excluded from scoring; preview only.')+' Choose Combined result to see all included cutoffs together.')
     }
    }
   }

   w.dapiSource.setOnAction{if(!w.syncing){if(w.region.getValue()==ALL_ANNOTATIONS)e.regions(s.frame.data).each{ann->e.regionProfile(s.frame.profile,e.regionKey(ann)).dapiVoteSource=w.dapiSource.getValue()};else profile.call(w).dapiVoteSource=w.dapiSource.getValue();activate.call(w,false)}}

   w.heldout.setOnAction{if(!w.syncing&&s.controls.heldout.isSelected()!=w.heldout.isSelected())s.controls.heldout.fire()}

   w.copy.setOnAction{

    try{

     activate.call(w,false);s.saveSettings.call()

     def targets=w.destinations.findAll{k,c->c.isVisible()&&c.isSelected()&&k!=w.region.getValue()}.keySet()

     if(targets.isEmpty())throw new IllegalStateException('Tick one or more destination regions.')

     def p=s.frame.profile

     if(channel=='DAPI')e.copyDAPIToRegions(p,w.region.getValue(),targets)

     else if(channel=='Double'){e.primaryPair().each{e.copyMarkerToRegions(p,it,w.region.getValue(),targets)}}

     else e.copyMarkerToRegions(p,channel,w.region.getValue(),targets)

     s.saveSettings.call();activate.call(w,false)

     s.status.setText('Copied '+(channel=='Double'?'cFos AND mCherry':channel)+' from '+w.region.getValue()+' to '+targets.join(', ')+'. Other channels preserved. Review, then apply.')

    }catch(Throwable ex){fail.call(ex)}

   }

  }

  def selectedWindow={windows[tabs.getSelectionModel().getSelectedItem()?.getUserData()]?:windows.DAPI}

  def sharedAction={String title,String key,String styleClass=null->

   def b=new Button(e.text(title));globalButtons[key]=b

   if(styleClass)b.getStyleClass().add(styleClass)

   b.setOnAction{
    try{
     def selectedView=selectedWindow.call();boolean all=selectedView.region.getValue()==ALL_ANNOTATIONS
     if(all){
      if(key in ['applyDAPI','applyCF','applyMC','apply']||key.startsWith('apply_'))selectedView.allPanel.metric.setValue(selectedView.allPanel.choices.find{it.kind=='combined'}.name)
      selectedView.allPanel.activate.call(false)
     }else activate.call(selectedWindow.call(),false)
     s.actions[key].fire()
     refresh.call()
    }catch(Throwable ex){fail.call(ex)}
   }

   b

  }

  def save=sharedAction('Save settings','saveSettings','apply-button')

  def applyDAPI=sharedAction('Apply DAPI QC','applyDAPI','apply-button')

  def applyCF=sharedAction('Apply cFos','applyCF','apply-button')
  def applyMC=sharedAction('Apply mCherry','applyMC','apply-button')
  def extraApply=e.markerTargets().findAll{!(it in ['cFos','mCherry'])}.collect{t->sharedAction('Apply '+e.label(t),'apply_'+t,'apply-button')}
  def apply=sharedAction('Apply full analysis','apply','apply-button')

  def export=sharedAction('Export all saved results','export','apply-button')
  def datasetAction=new Button()
  datasetAction.setOnAction{
   try{
    if(s.busy||s.closed||s.frame==null)throw new IllegalStateException('Load an image and wait for the current operation.')
    s.saveSettings.call()
    def transfer=new GroovyShell(ICHNOSChannelPreview.class.getClassLoader()).evaluate(s.project.getPath().getParent().resolve('scripts/ichnos/ImageTransfer.groovy').toFile())
    def present=e.regions(s.frame.data).collect{e.regionKey(it)}
    if(present.isEmpty())throw new IllegalStateException('Outline the source regions first.')
    transfer.open(app,s,'All',present.first())
   }catch(Throwable ex){fail.call(ex)}
  }
  s.actions.dataset=datasetAction
  def dataset=sharedAction('Apply all settings to dataset...','dataset','apply-button')
  dataset.setTooltip(new Tooltip('Use the current image as the source for nucleus QC and both markers. Settings are matched by region name; existing nuclei are reused.'))
 

  def reload=sharedAction('Reload image','reload')

  def close=new Button('Close preview');close.setOnAction{closeAll.call()}

  def footerSpacer=new Region();HBox.setHgrow(footerSpacer,Priority.ALWAYS)

  def toolbar=new HBox(10,save,applyDAPI,applyCF,applyMC,*extraApply,apply,export,dataset,footerSpacer,close);toolbar.setAlignment(javafx.geometry.Pos.CENTER_LEFT)

  globalStatus.setWrapText(true);globalStatus.textProperty().bind(s.status.textProperty());globalStatus.getStyleClass().add('preview-status')

  if(s.operation==null){def progressClass=new GroovyShell(ICHNOSChannelPreview.class.getClassLoader()).evaluate(s.project.getPath().getParent().resolve('scripts/ichnos/OperationProgress.groovy').toFile());s.operation=progressClass.create()}
  def activity=s.operation.view();s.progressView=activity
  globalStatus.visibleProperty().bind(s.operation.state.isNotEqualTo('RUNNING').and(s.operation.state.isNotEqualTo('FAILED').or(s.operation.message.isNotEqualTo(s.status.textProperty()))));globalStatus.managedProperty().bind(globalStatus.visibleProperty())
  def footer=new VBox(10,toolbar,activity,globalStatus);footer.getStyleClass().add('preview-footer')

  def headerSpacer=new Region();HBox.setHgrow(headerSpacer,Priority.ALWAYS)

  def setupProject=new Button('Edit project setup')

  setupProject.setOnAction{

   if(s.busy){s.status.setText('Wait for the current operation to finish.');return}

   try{

    if(s.frame!=null)s.saveSettings.call()

    def api=s.engine.configApi

    def setup=new GroovyShell(ICHNOSChannelPreview.class.getClassLoader()).evaluate(s.project.getPath().getParent().resolve('scripts/ichnos/ProjectSetup.groovy').toFile())

    def before=api.structuralSignature(api.load(s.project))
    setup.open(app,s.project,s.viewer.getImageData(),api,{cfg->
     if(before!=api.structuralSignature(cfg)){
      s.skipSaveOnClose=true;s.dispose.call();s.previewStage.hide()
      if(app.getStage().getProperties().get('P2_IMAGE_PREVIEW').is(s))app.getStage().getProperties().remove('P2_IMAGE_PREVIEW')
      if(s.reopenPreview!=null)s.reopenPreview.call()
      else new GroovyShell(ICHNOSChannelPreview.class.classLoader).evaluate(s.project.getPath().getParent().resolve('scripts/ichnos/AnalysisPreview.groovy').toFile())
     }else{s.load.call();s.intro?.replay?.call();s.openWindows?.call()}
    })

   }catch(Throwable ex){fail.call(ex)}

  }

  def headerTop=new HBox(12,heading,headerSpacer,setupProject,reload);headerTop.setAlignment(javafx.geometry.Pos.CENTER_LEFT)

  def header=new VBox(8,headerTop,imageTitle);header.getStyleClass().add('preview-header')



  def headerLayer=new StackPane(header)

  def logoPath=s.project.getPath().getParent().resolve('scripts/ichnos/assets/ichnos-logo.png')

  if(java.nio.file.Files.isRegularFile(logoPath)){

   // Composite the original white-background logo as a faint monochrome watermark.

   // The supplied image file is retained unchanged.

   def logo=new javafx.scene.image.ImageView(new javafx.scene.image.Image(logoPath.toUri().toString(),144d,96d,true,true))

   logo.setId('ichnos-watermark');logo.setAccessibleText('ICHNOS')

   logo.setFitWidth(144d);logo.setFitHeight(96d);logo.setPreserveRatio(true);logo.setSmooth(true)

   def white=new javafx.scene.effect.ColorInput(0d,0d,144d,96d,javafx.scene.paint.Color.WHITE)

   def inverted=new javafx.scene.effect.Blend(javafx.scene.effect.BlendMode.DIFFERENCE,white,null)

   def monochrome=new javafx.scene.effect.ColorAdjust();monochrome.setSaturation(-1d);monochrome.setInput(inverted)

   logo.setEffect(monochrome);logo.setBlendMode(javafx.scene.effect.BlendMode.SCREEN)

   logo.setOpacity(0.22d);logo.setMouseTransparent(true)

   StackPane.setAlignment(logo,javafx.geometry.Pos.CENTER_RIGHT)

   StackPane.setMargin(logo,new Insets(0d,270d,0d,0d))

   headerLayer.getChildren().add(logo)

  }

  def root=new BorderPane();root.getStyleClass().add('analysis-preview');root.setTop(headerLayer);root.setCenter(tabs);root.setBottom(footer)



  stage.initOwner(app.getStage());stage.setTitle('ICHNOS | Analysis preview')

  def introClass=new GroovyShell(ICHNOSChannelPreview.class.getClassLoader()).evaluate(s.project.getPath().getParent().resolve('scripts/ichnos/StartupIntro.groovy').toFile())
  def intro=introClass.wrap(root,app.getStage(),logoPath);s.intro=intro
  stage.getProperties().put('ICHNOSIntro',intro)
  def scene=new Scene(intro.root,1000,820)

  def base=s.project.getPath().getParent()

  // A fresh temporary stylesheet prevents JavaFX from reusing the old font after refresh.

  def styleCopy=java.nio.file.Files.createTempFile('ichnos-preview-','.css')

  java.nio.file.Files.copy(base.resolve('scripts/ichnos/Preview.css'),styleCopy,java.nio.file.StandardCopyOption.REPLACE_EXISTING)

  styleCopy.toFile().deleteOnExit()

  scene.getStylesheets().add(styleCopy.toUri().toString())

  stage.setScene(scene);stage.setMinWidth(860);stage.setMinHeight(660)

  def bounds=javafx.stage.Screen.getPrimary().getVisualBounds()

  stage.setWidth(Math.min(1020d,bounds.getWidth()-80));stage.setHeight(Math.min(870d,bounds.getHeight()-60))

  stage.setX(Math.max(bounds.getMinX(),Math.min(app.getStage().getX()+65,bounds.getMaxX()-stage.getWidth())))

  stage.setY(Math.max(bounds.getMinY(),Math.min(app.getStage().getY()+45,bounds.getMaxY()-stage.getHeight())))

  tabs.getSelectionModel().selectedItemProperty().addListener({obs,old,chosen->if(chosen!=null&&!s.closed){activate.call(windows[chosen.getUserData()],false);refresh.call()}} as ChangeListener)

  stage.setOnCloseRequest{event->

   event.consume();closeAll.call()

  }

  stage.setOnHidden{if(!s.closed){try{if(s.frame!=null)s.saveSettings.call()}catch(Throwable ex){fail.call(ex)};s.dispose.call()}}

  s.windows=windows;s.markerApplyRegions={String marker->ICHNOSChannelPreview.markerApplyRegions(s,marker)};s.uiRefresh=refresh;s.closeAll=closeAll;s.tabs=tabs;s.previewStage=stage

  s.openWindows={stage.show();stage.toFront()}

  // Retain tab selections and destination choices when replacing an older preview.

  windows.each{channel,w->

   def saved=s.resumeViews?.get(channel)

   if(saved!=null){

    w.syncing=true

    try{

    def restored=w.allChoices.find{it.name==saved.metric};if(restored!=null)w.metric.setValue(restored.name)

    w.region.setValue(saved.region)

    saved.destinations?.each{k,value->if(w.destinations[k]!=null)w.destinations[k].setSelected(value as boolean)}

    }finally{w.syncing=false}

   }

  }

  refresh.call()

  def selected=windows[s.resumeTab]?.tab?:windows.DAPI.tab

  tabs.getSelectionModel().select(selected)

  s.openWindows.call();activate.call(selectedWindow.call(),false);intro.play.call()

  windows

 }

}

return ICHNOSChannelPreview



