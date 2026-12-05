package kz.translator.probe;
import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Build;
import android.widget.*;
public final class ProbeActivity extends Activity {
 private int uid;
 private boolean pending;
 private TextView status;
 private CheckBox diagnostic;
 private Spinner voice;
 private boolean diagnosticRequest;
 private int voiceRequest;
 @Override public void onCreate(Bundle b) {
 super.onCreate(b);
 if(b!=null){uid=b.getInt("uid");pending=b.getBoolean("pending");diagnosticRequest=b.getBoolean("diagnostic");voiceRequest=b.getInt("voice");}
 LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(24,24,24,24);
 status=new TextView(this); status.setTextSize(20); status.setText("Выберите приложение, разрешите захват и откройте видео. Русская озвучка звучит поверх оригинала. Текст появляется в уведомлении."); l.addView(status);
 diagnostic=new CheckBox(this); diagnostic.setText("Только диагностика звука"); diagnostic.setChecked(diagnosticRequest); l.addView(diagnostic);
 voice=new Spinner(this);
 ArrayAdapter<String> voices=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"Русский голос · автоматически","Русский голос · обычный","Русский голос · ниже"});
 voices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
 voice.setAdapter(voices); voice.setSelection(voiceRequest); l.addView(voice);
 add(l,"VLC","org.videolan.vlc");
 add(l,"YouTube","com.google.android.youtube"); add(l,"TikTok","com.zhiliaoapp.musically"); add(l,"TikTok (другая версия)","com.ss.android.ugc.trill");
 Button stop=new Button(this); stop.setText("Остановить"); stop.setOnClickListener(v->stopService(new Intent(this,ProbeService.class))); l.addView(stop);
 setContentView(l);
 }
 private void add(LinearLayout l,String title,String pkg) {
 Button b=new Button(this); b.setText(title); b.setOnClickListener(v->{
 if(pending)return;
 diagnosticRequest=diagnostic.isChecked();
 voiceRequest=voice.getSelectedItemPosition();
 if(!diagnosticRequest){
   try(LocalTranslation model=new LocalTranslation(this)){
     if(!model.installed()){status.setText("Сначала скачайте модель в разделе «Голосовой перевод».");return;}
   }
 }
 try {uid=getPackageManager().getApplicationInfo(pkg,0).uid;} catch(PackageManager.NameNotFoundException e){status.setText("Приложение не установлено");return;}
 pending=true;
 if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},10); else notificationConsent();
 }); l.addView(b);
 }
 private void notificationConsent(){
 if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
 requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},12);
 }else consent();
 }
 private void consent(){try{startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),11);}catch(RuntimeException e){pending=false;status.setText("Запрос захвата недоступен");}}
 @Override protected void onSaveInstanceState(Bundle b){b.putInt("uid",uid);b.putBoolean("pending",pending);b.putBoolean("diagnostic",diagnosticRequest);b.putInt("voice",voiceRequest);super.onSaveInstanceState(b);}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==10&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&uid>0)notificationConsent();else if(r==10){pending=false;status.setText("Нет разрешения на звук");}else if(r==12){if(pending&&uid>0&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)consent();else{pending=false;status.setText("Для диагностики разрешите уведомления: в них результат и кнопка остановки.");}}}
 @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(r==11)pending=false;if(r==11&&c==RESULT_OK&&d!=null&&uid>0){try{startForegroundService(new Intent(this,ProbeService.class).putExtra("consent",d).putExtra("uid",uid).putExtra("dub",!diagnosticRequest).putExtra("voice",voiceRequest));}catch(RuntimeException e){status.setText("Не удалось запустить захват");return;}status.setText(diagnosticRequest?"Откройте выбранное видео. Проверка длится 30 секунд. Результат — в уведомлении.":"Откройте выбранное видео. Остановить перевод можно в уведомлении.");}else if(r==11)status.setText("Захват не разрешён");}
}
