import app.morphe.patches.youtube.misc.settings.PreferenceScreen;
import app.morphe.patcher.patch.Patch;
import com.revanced.patches.youtube.network.dpi.ByeDpiBypassPatchKt;
public class Smoke {
 public static void main(String[] args) throws Exception {
  java.nio.file.Files.write(java.nio.file.Path.of("work/resolved-defaults.json"),app.rlx.patches.shared.RlxBuildInfo.INSTANCE.getDefaultsJson());
  Patch p=ByeDpiBypassPatchKt.getByeDpiBypassPatch();
  System.out.println(p.getName()+" default="+p.getDefault()+" dependencies="+p.getDependencies().size());
  if(!p.getDefault()||p.getDependencies().size()!=2)throw new AssertionError();
  var compat=p.getCompatibility().getFirst();
  if(!"com.google.android.youtube".equals(compat.getPackageName()))throw new AssertionError();
  for(String v:java.util.List.of("21.35.448","21.47.483")){
   if(compat.getTargets().stream().noneMatch(t->v.equals(t.getVersion())))throw new AssertionError(v);
   System.out.println("Declared: "+v);
  }
  ByeDpiBypassPatchKt.registerPreference();ByeDpiBypassPatchKt.registerPreference();
  var group=PreferenceScreen.INSTANCE.getSPONSORBLOCK().getGroup();
  var prefs=group.getPreferences().stream().filter(x->"cxstx_byedpi".equals(x.getKey())).toList();
  if(prefs.size()!=1||!prefs.get(0).getTag().endsWith(".ByeDpiPreference")||!group.getKey().contains("integrations"))throw new AssertionError();
  System.out.println(group.getKey()+" -> "+prefs.get(0).getTag());
  try(var stream=p.getExtensionStreamProviders$morphe_patcher().getFirst().get().iterator().next().get()){
    if(!new String(stream.readNBytes(3)).equals("dex"))throw new AssertionError();
  }
  for(String abi : new String[]{"arm64-v8a","armeabi-v7a"}) {
    try(var lib=ByeDpiBypassPatchKt.class.getResourceAsStream("/assets/cxstx/byedpi/"+abi+"/libbyedpi_hook.so")){
      if(lib==null || lib.read()!=127) throw new AssertionError(abi);
    }
  }
  System.out.println("MPP resources and extension provider OK");
 }
}
