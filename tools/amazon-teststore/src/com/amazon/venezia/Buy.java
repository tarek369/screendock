package com.amazon.venezia;
import android.app.Activity; import android.content.Intent; import android.os.Bundle; import android.widget.TextView;
public class Buy extends Activity { public void onCreate(Bundle b){ super.onCreate(b); android.util.Log.i("TESTSTORE","PURCHASE WINDOW OPEN"); TextView t=new TextView(this); t.setTextSize(30); t.setPadding(40,300,40,0); t.setText("TEST PURCHASE WINDOW"); setContentView(t);}
 protected void onDestroy(){ super.onDestroy(); sendBroadcast(new Intent("com.amazon.inapp.purchasing.NOTIFY").setPackage("com.cressu.screendock").putExtra("response_type","purchase_response").putExtra("requestId",getIntent().getStringExtra("requestId"))); } }
