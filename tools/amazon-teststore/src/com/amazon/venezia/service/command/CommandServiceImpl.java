package com.amazon.venezia.service.command;
import android.app.Service; import android.content.*; import android.os.*; import android.provider.Settings; import android.util.Log; import java.util.*;
import com.amazon.d.a.d; import com.amazon.d.a.c; import com.amazon.d.a.i; import com.amazon.d.a.j;
public class CommandServiceImpl extends Service {
 int set(String k){ return Settings.Global.getInt(getContentResolver(), k, 0); }
 String token() throws Exception {
  byte[] cert=getPackageManager().getPackageInfo(getPackageName(),64).signatures[0].toByteArray();
  java.security.cert.X509Certificate x=(java.security.cert.X509Certificate)java.security.cert.CertificateFactory.getInstance("X509").generateCertificate(new java.io.ByteArrayInputStream(cert));
  String data=com.amazon.c.a.a.c.a(x.getSignature());
  java.io.ByteArrayOutputStream o=new java.io.ByteArrayOutputStream(); java.io.InputStream in=getAssets().open("k.der"); int b; while((b=in.read())>=0)o.write(b);
  java.security.Signature s=java.security.Signature.getInstance("SHA384withRSA");
  s.initSign(java.security.KeyFactory.getInstance("RSA").generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(o.toByteArray()))); s.update(data.getBytes());
  return com.amazon.c.a.a.c.a(s.sign()); }
 public IBinder onBind(Intent n){ return new d.a(){ public void a(final c cmd, final i cb) throws RemoteException {
  final String name=cmd.b(); final Map in=cmd.c(); Log.i("TESTSTORE","command "+name+" v"+cmd.a());
  final Map<String,Object> m=new HashMap<>(); m.put("userId","u1"); m.put("marketplace","US"); m.put("countryCode","US");
  long wait=300;
  if(name.contains("purchase_updates")){ m.put("receipts","[]"); m.put("revocations","[]"); m.put("cursor","c"); m.put("hasMore","false"); m.put("requestId",in.get("requestId")); wait=set("fake_slow"); }
  else if(name.toLowerCase().contains("user")) wait=set("fake_slow");
  else if(in.containsKey("skus")){ if(set("fake_missing")==0) m.put("unlock_pro","{\"itemType\":\"ENTITLED\",\"description\":\"d\",\"iconUrl\":\"u\",\"title\":\"Pro\""+(set("fake_noprice")==1?"":",\"price\":\"$8.88\"")+"}"); }
  else if(name.equals("purchase_item")) m.put("purchaseItemIntent", new Intent().setClassName("com.amazon.venezia","com.amazon.venezia.Buy").putExtra("requestId",(String)in.get("requestId")));
  else if(name.contains("response")) m.put("receipt","{\"orderStatus\":\"FAILED\"}");
  SystemClock.sleep(wait); Log.i("TESTSTORE","answer "+name);
  try{ final String t=token(); cb.a((j)new j.a(){ public String a(){return t;} public Map b(){return m;} }); }catch(Exception e){ Log.e("TESTSTORE","x",e);} } }; } }
