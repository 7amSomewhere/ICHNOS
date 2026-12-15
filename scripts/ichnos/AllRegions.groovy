
import javafx.beans.value.ChangeListener
import javafx.geometry.Insets
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.scene.paint.Color
import javafx.scene.shape.Circle

/** Edits one parameter across every configured annotation on the current image. */
class ICHNOSAllRegionsPanel {
 static void value(core,Map p,Collection keys,Map m,double number){
  if(m.kind=='combined'||m.readOnly==true)throw new IllegalArgumentException('Edit shared nucleus geometry in DAPI.')
  if(!Double.isFinite(number)||(m.bounded&&(number<0d||number>1d)))throw new IllegalArgumentException('Enter a finite cutoff in the displayed range.')
  keys.each{key->
   def rp=core.regionProfile(p,key)
   if(m.kind=='vote')rp[m.target+'Cutoff']=number
   else{
    def rule=rp.filters[m.id]
    if(rule==null)rp.filters[m.id]=rule=[measurement:m.key,target:m.ruleTarget?:m.target,direction:m.direction?:'min',active:false,reviewOnly:false]
    rule.cutoff=number
   }
  }
 }
 static void include(core,Map p,Collection keys,Map m,boolean enabled){
  if(m.kind=='combined'||m.readOnly==true)throw new IllegalArgumentException('Edit shared nucleus geometry in DAPI.')
  keys.each{key->
   def rp=core.regionProfile(p,key)
   if(m.kind=='vote')core.useClassifier(rp,m.target,enabled)
   else{
    if(rp.filters[m.id]==null)throw new IllegalStateException('Choose a parameter first.')
    rp.filters[m.id].active=enabled
   }
  }
 }
 static Map build(Map s,Class ui,String initialChannel='DAPI'){
  def e=s.engine,v=[syncing:false,choices:[]]
  def channel=new ComboBox<String>();channel.items.addAll(e.analysisTabs());channel.value=initialChannel
  channel.setConverter(new javafx.util.StringConverter<String>(){String toString(String value){value=='Double'?e.label('Double'):e.label(value?:'DAPI')};String fromString(String value){value}})
  def metric=new ComboBox<String>(),slider=new Slider(0d,1d,0.5d),cutoff=new TextField(),use=new CheckBox('Include in scoring for every region')
  metric.maxWidth=Double.MAX_VALUE;cutoff.prefWidth=155;cutoff.maxWidth=190
  def guide=ui.guidedSlider(slider),mixed=new Label(),legend=new Label(),totals=new Label()
  [mixed,legend,totals].each{it.wrapText=true}
  mixed.styleClass.add('preview-muted');legend.styleClass.add('preview-muted');totals.styleClass.add('preview-tally')
  def title=new Label(),description=new Label();[title,description].each{it.wrapText=true}
  title.styleClass.add('preview-card-title');description.styleClass.add('preview-muted')
  def numeric=new VBox(10,guide.node,new HBox(12,new Label('Cutoff'),cutoff),use)
  def adjust=new VBox(13,title,description,new Label('Parameter'),metric,legend,mixed,numeric);adjust.styleClass.add('preview-card')
  def summaryTitle=new Label('Results by annotation');summaryTitle.styleClass.add('preview-card-title')
  def summary=new VBox(13,summaryTitle,totals);summary.styleClass.add('preview-card');summary.prefWidth=300;summary.minWidth=260;summary.maxWidth=340
  HBox.setHgrow(adjust,Priority.ALWAYS);adjust.minWidth=400
  def view=new Button('Show DAPI')
  def spacer=new Region();HBox.setHgrow(spacer,Priority.ALWAYS)
  def bar=new HBox(12,new Label('CHANNEL'),channel,spacer,view);bar.alignment=javafx.geometry.Pos.CENTER_LEFT
  def note=new Label('EDITING ALL ANNOTATIONS ON THIS IMAGE');note.styleClass.add('preview-kicker')
  def scope=new Label('Moving a slider sets that cutoff in every region on this image. Use Save settings to retain your edits, and Apply to save the resulting classifications.');scope.wrapText=true;scope.styleClass.add('model-status')
  def cards=new HBox(16,adjust,summary);cards.alignment=javafx.geometry.Pos.TOP_LEFT
  def body=new VBox(16,bar,note,scope,cards);body.padding=new Insets(22)
  def scroll=new ScrollPane(body);scroll.fitToWidth=true
  def tab=new Tab('All regions');tab.closable=false;tab.userData='Overview';tab.graphic=new Circle(4d,Color.web('#d9b6d2'))
  tab.content=scroll
  v.putAll([tab:tab,channel:channel,metric:metric,slider:slider,cutoff:cutoff,use:use,totals:totals,mixed:mixed,body:body,summary:summary])
  def keys={s.frame==null ? [] : e.regions(s.frame.data).collect{e.regionKey(it)}}
  def mode={v.choices.find{it.name==metric.value}}
  def fail={Throwable ex->s.status.setText(ex.message?:ex.toString())}
  def refresh,activate
  def choices={
   v.syncing=true
   try{
    v.choices=channel.value=='Double' ? [s.modeDefinitions.find{it.id=='combined'}]:s.modeDefinitions.findAll{it.target==channel.value}.sort{it.order?:0}
    metric.items.setAll(v.choices*.name);metric.value=v.choices.find{it.kind=='combined'}.name
   }finally{v.syncing=false}
  }
  metric.setConverter(new javafx.util.StringConverter<String>(){String toString(String name){def m=v.choices.find{it.name==name};e.text(m?.commonLabel?:m?.name?:name?:'')};String fromString(String name){name}})
  metric.setCellFactory{new ListCell<String>(){protected void updateItem(String name,boolean empty){super.updateItem(name,empty);def m=v.choices.find{it.name==name};setText(empty?null:e.text(m?.commonLabel?:m?.name?:name?:''))}}}
  activate={boolean showChannels=false->
   if(s.closed||s.busy||s.frame==null)return
   def m=mode.call(),present=keys.call();if(m==null||present.isEmpty())return
   // Initialize every region before the painter reads its rule. New entries stay inactive.
   if(!(m.kind in ['combined','vote']))present.each{key->
    ui.rule(s,e.regionProfile(s.frame.profile,key),m,s.frame.rows.findAll{it.regionKey==key})
   }
   s.previewAllRegions=true;s.activeWindow='Overview'
   s.activate.call(present.first(),m.name,channel.value=='Double'?'DAPI':channel.value)
   if(showChannels)s.displayChannels.call(channel.value)
  }
  refresh={
   if(s.closed)return
   body.disable=s.busy||s.frame==null
   if(s.frame==null)return
   def m=mode.call();if(m==null)return
   v.syncing=true
   try{
    def present=keys.call(),f=s.frame
    def help=ui.parameterHelp(m,channel.value,e);title.text=e.text(help.title);description.text=e.text(help.description)
    view.text=e.text('Show '+(channel.value=='Double'?e.primaryPair().collect{e.channel(it)}.join(' and '):channel.value))
    boolean combined=m.kind=='combined'
    numeric.visible=!combined;numeric.managed=!combined
    boolean unavailableVote=(m.kind=='vote'&&m.target in e.markerTargets()&&f.models[m.target]==null)||(m.id=='DAPI_vote_min'&&!e.dapiClassifierAvailable())
    slider.disable=m.readOnly==true||unavailableVote;cutoff.disable=m.readOnly==true||unavailableVote;use.disable=m.readOnly==true||unavailableVote
    ui.updateSliderGuide(guide,m)
    if(!combined){
     def settings=present.collect{k->
      def rp=e.regionProfile(f.profile,k),rs=f.rows.findAll{it.regionKey==k}
      ui.rule(s,rp,m,rs)
      [key:k,cutoff:(m.kind=='vote'?rp[m.target+'Cutoff']:rp.filters[m.id].cutoff) as double,active:m.kind=='vote'?e.markerMode(rp,m.target)=='classifier':rp.filters[m.id].active==true]
     }
     def values=f.rows.collect{it.values[m.key]}.findAll{e.validMeasurement(it)}.sort()
     double low=m.signed?(values?Math.min(-1d,values.first() as double):-1d):0d
     double high=m.bounded?1d:values?Math.max(1d,values.last() as double)*1.05d:100d
     low=Math.min(low,settings*.cutoff.min() as double);high=Math.max(high,settings*.cutoff.max() as double)
     slider.min=low;slider.max=high;slider.value=settings.first().cutoff;cutoff.text=Double.toString(settings.first().cutoff)
     use.selected=settings.every{it.active};use.indeterminate=settings.any{it.active}&&!settings.every{it.active}
     boolean same=settings*.cutoff.unique().size()==1
     mixed.text=(same?'Same cutoff in all '+present.size()+' regions.':'Mixed current cutoffs: '+settings.collect{it.key+' '+String.format(java.util.Locale.ROOT,'%.4g',it.cutoff)}.join(' | ')+'. Moving the slider sets one value for all.')+' Enabled in '+settings.count{it.active}+' of '+present.size()+'.'
     if(m.readOnly==true)mixed.text='Shared nucleus geometry: change this parameter in the DAPI channel.'
     if(unavailableVote)mixed.text='No trained '+e.label(m.target)+' classifier. Using the included fluorescence cutoffs instead.'
     legend.text='Blue: passes this parameter | Orange: fails | Grey: missing measurement | All annotations'
    }else{
     mixed.text='All enabled rules are combined separately for each annotation.'
     legend.text=channel.value=='DAPI'?'Blue: accepted | Dark red: excluded | Yellow: unresolved | All annotations':'Marker results use the same accepted DAPI nuclei in every annotation.'
    }
    totals.text=present.collect{k->
     def rs=f.rows.findAll{it.regionKey==k}
     if(m.kind!='combined'){
      def rp=e.regionProfile(f.profile,k),checks=rs.collect{row->
       if(m.kind=='vote'){def x=row.values[m.key];return !e.validMeasurement(x)?'missing':(x as double)>(rp[m.target+'Cutoff'] as double)?'pass':'fail'}
       e.testRule(row,m.id,rp.filters[m.id]).state
      }.countBy{it}
      return k+'\n'+(checks.pass?:0)+' pass | '+(checks.fail?:0)+' fail | '+(checks.missing?:0)+' missing'
     }
     if(channel.value=='DAPI'){def n=rs.countBy{it.dapi};return k+'\n'+(n.count?:0)+' accepted | '+(n.ignore?:0)+' excluded | '+(n.review?:0)+' unresolved'}
     def accepted=rs.findAll{it.dapi=='count'}
     if(channel.value=='Double')return k+'\n'+accepted.count{e.pairPositive(it)}+' double-positive | '+accepted.count{e.pairUnscored(it)}+' unscored'
     String role=channel.value
     def rp=e.regionProfile(f.profile,k)
     String readiness=e.markerConfigured(rp,role,f.models)?'':(e.markerMode(rp,role)=='classifier'?'\nClassifier selected but not trained.':'\nNo fluorescence cutoff included.')
     return k+'\n'+accepted.count{it[role]==true}+' positive | '+accepted.count{it[role]==false}+' negative | '+accepted.count{it[role]==null}+' unscored'+readiness
    }.join('\n\n')
   }finally{v.syncing=false}
  }
  def edit={double number->
   if(v.syncing||s.busy||s.frame==null)return
   value(e,s.frame.profile,keys.call(),mode.call(),number);activate.call(false)
  }
  channel.setOnAction{if(!v.syncing){try{choices.call();activate.call(false)}catch(Throwable ex){fail.call(ex)}}}
  metric.setOnAction{if(!v.syncing){try{activate.call(false)}catch(Throwable ex){fail.call(ex)}}}
  slider.valueProperty().addListener({obs,old,number->if(!v.syncing){try{edit.call(number.doubleValue())}catch(Throwable ex){fail.call(ex)}}} as ChangeListener)
  cutoff.setOnAction{if(!v.syncing){try{edit.call(Double.parseDouble(cutoff.text))}catch(Throwable ex){fail.call(ex)}}}
  cutoff.focusedProperty().addListener({obs,old,focused->
   if(focused)v.textBefore=cutoff.text
   else if(!v.syncing&&cutoff.text!=v.textBefore){try{edit.call(Double.parseDouble(cutoff.text))}catch(Throwable ex){fail.call(ex)}}
  } as ChangeListener)
  use.setOnAction{if(!v.syncing&&!s.busy&&s.frame!=null){try{include(e,s.frame.profile,keys.call(),mode.call(),use.selected);activate.call(false)}catch(Throwable ex){fail.call(ex)}}}
  view.setOnAction{activate.call(true)}
  v.activate=activate;v.refresh=refresh;v.mode=mode;v.keys=keys
  choices.call()
  v
 }
}
return ICHNOSAllRegionsPanel
