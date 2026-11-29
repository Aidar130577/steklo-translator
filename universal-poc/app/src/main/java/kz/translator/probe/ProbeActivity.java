package kz.translator.probe;
import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.*;
public final class ProbeActivity extends Activity {
 private int uid;
 private TextView status;
 @Override public void onCreate(Bundle b) {
 super.onCreate(b);
 LinearLayout l=new LinearLayout(this); l.setOrientation(1); l.setPadding(24,24,24,24);
 status=new TextView(this); status.setTextSize(20); status.setText("Проверка звука: выберите приложение, разрешите захват, откройте видео. Только измерения, без записи речи."); l.addView(status);
 add(l,"YouTube","com.google.android.youtube"); add(l,"TikTok","com.zhiliaoapp.musically"); add(l,"TikTok (другая версия)","com.ss.android.ugc.trill");
 Button stop=new Button(this); stop.setText("Остановить"); stop.setOnClickListener(v->stopService(new Intent(this,ProbeService.class))); l.addView(stop);
 setContentView(l);
 }
 private void add(LinearLayout l,String title,String pkg) {
 Button b=new Button(this); b.setText(title); b.setOnClickListener(v->{
 try {uid=getPackageManager().getApplicationInfo(pkg,0).uid;} catch(PackageManager.NameNotFoundException e){status.setText("Приложение не установлено");return;}
 if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},10); else consent();
 }); l.addView(b);
 }
 private void consent(){startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),11);}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==10&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&uid>0)consent();}
 @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(r==11&&c==RESULT_OK&&d!=null&&uid>0){startForegroundService(new Intent(this,ProbeService.class).putExtra("consent",d).putExtra("uid",uid));status.setText("Откройте выбранное видео. Проверка длится 30 секунд. Результат — в уведомлении.");}else if(r==11)status.setText("Захват не разрешён");}
}
