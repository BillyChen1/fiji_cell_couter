import ij.*
import ij.io.*
import ij.process.*
import ij.plugin.filter.MaximumFinder
import ij.plugin.filter.ThresholdToSelection
import java.util.zip.*
import groovy.transform.CompileStatic
import java.security.MessageDigest

@CompileStatic
class Screen {
 static void save(ImageProcessor p,File dir,String name){
  def fs=new FileSaver(new ImagePlus(name,p))
  String path=new File(dir,name).path
  if(!(name.endsWith('.png')?fs.saveAsPng(path):fs.saveAsTiff(path)))throw new IOException(path)
 }
 static String fmt(double x){String.format(Locale.US,'%.6f',x)}
 // Rasterize in the full image coordinate system so ROI offsets and holes survive.
 static ImageProcessor readMask(File input,int w,int h){
  if(!input.name.endsWith('.roi'))return IJ.openImage(input.path).getProcessor()
  def roi=new RoiDecoder(input.path).getRoi()
  if(roi==null || !roi.isArea())throw new IOException('Expected an ImageJ area ROI')
  if(!new java.awt.Rectangle(w,h).contains(roi.getBounds()))throw new IOException('ROI outside image bounds')
  def mask=new ByteProcessor(w,h)
  mask.setValue(255)
  mask.fill(roi)
  return mask
 }
 static List measure(File src,File input,File dir,Map<String,String> cfg){
  int radius=cfg.radius.toInteger(),cut=cfg.cut.toInteger(),minRing=cfg.minRing.toInteger(),minArea=cfg.minArea.toInteger()
  double percent=cfg.percent.toDouble(),smooth=cfg.smooth.toDouble(),bg=cfg.background.toDouble(),threshold=cfg.threshold.toDouble(),prom=cfg.prominence.toDouble(),um=cfg.um.toDouble()
  if(!(radius>=1 && radius<=40 && cut>=1 && cut<=255 && percent>0 && percent<=100 && minRing>=1 && minArea>=0 && smooth>0 && bg>smooth && bg<=200 && threshold>=1 && threshold<=255 && prom>0 && prom<=255 && um>=0 && Double.isFinite(um))) throw new IllegalArgumentException('Invalid parameters')
  def image=IJ.openImage(src.path)
  if(!image || image.stackSize!=1 || image.bitDepth!=24)throw new IOException('Expected single RGB TIFF')
  ColorProcessor raw=(ColorProcessor)image.getProcessor()
  int w=raw.width,h=raw.height,n=w*h
  ImageProcessor mask=readMask(input,w,h)
  if(mask.width!=w || mask.height!=h || mask.bitDepth!=8)throw new IOException('Mask size or type mismatch')
  int area=0,rmax=0,gmax=0
  for(int i=0;i<n;i++){
   if(mask.get(i)==0)continue
   if(mask.get(i)!=255)throw new IOException('Mask must be 0/255')
   area++;int v=raw.get(i)
   rmax=Math.max(rmax,(v>>16)&255);gmax=Math.max(gmax,(v>>8)&255)
  }
  if(area==0)throw new IOException('Empty mask')
  if(input.name.endsWith('.roi')){
   save(mask,dir,'roi_mask.png')
   new File(dir,'source.roi').bytes=input.bytes
  }
  // A nonzero maximum in both channels is ambiguous. Never choose by brightness.
  String ch=cfg.channel
  if(ch=='auto')ch=rmax>0 && gmax==0?'R':gmax>0 && rmax==0?'G':'?'
  if(ch!='R' && ch!='G')throw new IOException('Set channel to R or G explicitly')
  def signal=raw.getChannel(ch=='R'?1:2,null)
  // Difference of Gaussians is used only for segmentation. Measure the untouched signal.
  def blue=raw.getChannel(3,null)
  def background=blue.duplicate()
  blue.blurGaussian(smooth);background.blurGaussian(bg)
  blue.copyBits(background,0,0,Blitter.SUBTRACT)
  def nuclei=new MaximumFinder().findMaxima(blue,prom,threshold,MaximumFinder.SEGMENTED,false,false)
  if(nuclei==null)throw new IOException('Segmentation cancelled')
  // Four-connected components are measured on the entire field before ROI selection.
  // ids: 0 background, -1 visited but excluded, positive values index rows.
  // Each row stores area, centroid x/y, bounding box left/top/right/bottom,
  // edge flag, ring area, intensity sum, bright pixel count and classification.
  int[] ids=new int[n],q=new int[n],owner=new int[n],dist=new int[n]
  int[] delta=[-1,1,-w,w] as int[]
  List<int[]> rows=new ArrayList<int[]>()
  rows.add(new int[12])
  int small=0
  for(int i=0;i<n;i++){
   if(ids[i]!=0 || nuclei.get(i)==0)continue
   int count=1;long sx=0,sy=0
   q[0]=i;ids[i]=-1
   int[] a=new int[12];a[3]=w;a[4]=h
   for(int j=0;j<count;j++){
    int p=q[j],x=p%w,y=p.intdiv(w)
    sx+=x;sy+=y;a[3]=Math.min(a[3],x);a[4]=Math.min(a[4],y)
    a[5]=Math.max(a[5],x);a[6]=Math.max(a[6],y)
    for(int d:delta){
     int t=p+d
     if(t<0||t>=n||Math.abs(t%w-x)>1){a[7]=1;continue}
     if(mask.get(t)==0)a[7]=1
     if(ids[t]==0 && nuclei.get(t)>0){ids[t]=-1;q[count++]=t}
    }
   }
   // Test the rounded centroid after flood fill to avoid splitting nuclei at ROI edges.
   int cx=(int)Math.round(sx/(double)count),cy=(int)Math.round(sy/(double)count)
   if(mask.get(cy*w+cx)==0)continue
   if(count<=minArea){small++;continue}
   int id=rows.size()
   a[0]=count;a[1]=cx;a[2]=cy;rows.add(a)
   for(int j=0;j<count;j++)ids[q[j]]=id
  }
  // Nearest boundary wins. Outside and small nuclei also reserve their surroundings.
  for(int p=0;p<n;p++){
   if(ids[p]==0)continue
   int x=p%w
   if(x>0 && x<w-1 && p>=w && p<n-w && ids[p-1]!=0 && ids[p+1]!=0 && ids[p-w]!=0 && ids[p+w]!=0)continue
   for(int dy=-radius;dy<=radius;dy++)for(int dx=-radius;dx<=radius;dx++){
    int d=dx*dx+dy*dy,t=p+dy*w+dx
    if(d>radius*radius||x+dx<0||x+dx>=w||t<0||t>=n||mask.get(t)==0||ids[t]!=0)continue
    if(dist[t]==0||dist[t]>d){dist[t]=d;owner[t]=ids[p]}
    else if(dist[t]==d && owner[t]!=ids[p])owner[t]=0
   }
  }
  // Only positive owners are measured. Ties and excluded neighbours contribute nothing.
  for(int p=0;p<n;p++)if(owner[p]>0){
   int[] a=rows.get(owner[p]);int v=signal.get(p)
   a[8]++;a[9]+=v;if(v>=cut)a[10]++
  }
  def csv=new PrintWriter(new File(dir,'cells.csv'),'UTF-8')
  csv.println('ID,X_px,Y_px,Nucleus_px2,Ring_px2,Signal_mean,Above_cut_px2,Signal_percent,Screen,Review')
  def zip=new ZipOutputStream(new FileOutputStream(new File(dir,'rings.zip')))
  int[] totals=new int[4];int large=0,near=0
  try{
   for(int id=1;id<rows.size();id++){
    int[] a=rows.get(id)
    // Insufficient ring area takes precedence over the positive fraction test.
    int status=a[8]<minRing?1:a[10]*100d>=percent*a[8]?2:3
    totals[status]++;a[11]=status
    String name=['','Uncertain','Positive','Negative'].get(status)
    boolean border=status>=2 && Math.abs(a[10]*100d-percent*a[8])<=5*a[8]
    if(border)near++
    if(a[0]>2000)large++
    String flag=(a[7]>0?'edge ':'')+(a[0]>2000?'large ':'')+(border?'borderline':'')
    csv.println([id,a[1],a[2],a[0],a[8],a[8]?fmt(a[9]/(double)a[8]):'NA',a[10],a[8]?fmt(100d*a[10]/a[8]):'NA',name,flag.trim()].join(','))
    if(a[8]==0)continue
    // Convert the small local ring mask to an ROI, then restore full image coordinates.
    int x0=Math.max(0,a[3]-radius),y0=Math.max(0,a[4]-radius)
    int ww=Math.min(w,a[5]+radius+1)-x0,hh=Math.min(h,a[6]+radius+1)-y0
    def local=new ByteProcessor(ww,hh)
    for(int y=0;y<hh;y++)for(int x=0;x<ww;x++)if(owner[(y+y0)*w+x+x0]==id)local.set(x,y,255)
    local.setThreshold(255,255,ImageProcessor.NO_LUT_UPDATE)
    def roi=new ThresholdToSelection().convert(local)
    def b=roi.bounds;roi.setLocation(x0+b.x,y0+b.y)
    String key=String.format('Cell_%04d_',id)+name
    roi.setName(key);zip.putNextEntry(new ZipEntry(key+'.roi'));zip.write(RoiEncoder.saveAsByteArray(roi));zip.closeEntry()
   }
   if(csv.checkError())throw new IOException('CSV write failed')
  }finally{zip.close();csv.close()}
  def overlay=raw.duplicate()
  def positive=new ByteProcessor(w,h),all=new ByteProcessor(w,h)
  for(int p=0;p<n;p++){
   if(mask.get(p)>0 && (p<4*w||p>=n-4*w||p%w<4||p%w>=w-4||mask.get(p-4)==0||mask.get(p+4)==0||mask.get(p-4*w)==0||mask.get(p+4*w)==0)){
    raw.set(p,0xffffff);overlay.set(p,0xffffff)
   }
   int id=ids[p];if(id<=0)continue
   int status=rows.get(id)[11]
   all.set(p,255);if(status==2)positive.set(p,255)
   for(int d:delta)if(p+d<0||p+d>=n||ids[p+d]!=id){
    overlay.set(p,status==2?0xffe500:status==1?0xff8000:0x28cbd3);break
   }
  }
  raw.setInterpolationMethod(ImageProcessor.BILINEAR)
  save(raw.resize(Math.min(1000,w)),dir,'roi.png')
  save(overlay,dir,'overlay.png');save(all,dir,'nuclei.png');save(positive,dir,'positive.png')
  // Uncertain nuclei count toward Total only. Density uses the entire ROI area.
  int classified=totals[2]+totals[3]
  double mm=area*um*um/1e6d
  return [w,h,ch,area,rows.size()-1,totals[2],totals[3],totals[1],classified?fmt(100d*totals[2]/classified):'NA',um?fmt(mm):'NA',um && classified?fmt(totals[2]/mm):'NA',small,large,near,area==n?'FULL_MASK':classified?'SCREEN':'NO_CLASSIFIED']
 }
}

// Fiji and the PowerShell launcher share the same settings and processing loop.
def cli=binding.hasVariable('args') && args.length>0
def folder=cli?args[0]:new DirectoryChooser('Select fiji_demo').getDirectory()
if(!folder)return
def root=new File(folder.toString())
def inputs=new File(root,'origin').listFiles().findAll{it.name==~/(?i).*\.tiff?/}.sort{it.name}
def stem={it.name.replaceFirst(/(?i)\.tiff?$/,'')}
def params=cli?args.toList().drop(1):[]
boolean useRoi=params.remove((Object)'--roi_mask')
def one=params?params[0]:''
if(!cli){
 def dialog=new ij.gui.GenericDialog('Cell screening')
 dialog.addChoice('Mode',['PNG Mask (PNG)','ROI Mask (.roi)'] as String[],'PNG Mask (PNG)')
 dialog.addChoice('Image',(['ALL']+inputs.collect(stem)) as String[],'ALL')
 dialog.addStringField('Override (key=value key=value)','',40)
 dialog.showDialog()
 if(dialog.wasCanceled())return
 useRoi=dialog.getNextChoiceIndex()==1
 one=dialog.nextChoice
 if(one=='ALL')one=''
 binding.setVariable('changes',dialog.nextString)
}
def override=cli?params.drop(1).join(' '):binding.getVariable('changes')
def settings=new Properties()
new File(root,'settings.properties').withReader('UTF-8'){settings.load(it)}
def keys='smooth background threshold prominence minArea radius cut percent minRing channel um'.split(' ')
def edit=[:]
override.tokenize().each{part->
 def kv=part.split('=')
 if(kv.size()!=2 || !(kv[0] in keys))throw new IllegalArgumentException(part)
 edit[kv[0]]=kv[1]
}
def jobs=inputs.findAll{!one || stem(it)==one || it.name==one}
if(!jobs)throw new IllegalArgumentException("No TIFF matched: "+one)
def mode=useRoi?'roi_mask':'png_mask'
def out=new File(root,'output/'+new java.text.SimpleDateFormat('yyyyMMdd_HHmmss_SSS').format(new Date())+'_'+mode+(one?'_single':'_batch'))
if(!out.mkdirs())throw new IOException(out.path)
new File(out,'settings.properties').bytes=new File(root,'settings.properties').bytes
def csv=new File(out,'summary.csv')
csv.text='Image,Marker,Duplicate_of,Width,Height,Channel,ROI_px2,Total,Positive,Negative,Uncertain,Positive_pct,ROI_mm2,Positive_per_mm2,Small_excluded,Large,Borderline,Status,'+keys.collect{'cfg_'+it}.join(',')+',ROI_mode\n'
def log=new File(out,'run.log')
log.text="Mode: $mode\n"
def seen=[:];int ok=0, skipped=0
def digest={file->MessageDigest.getInstance('SHA-256').digest(file.bytes).encodeHex().toString()}
def quote={v->'"'+v.toString().replace('"','""')+'"'}
for(file in jobs){
 def id=stem(file)
 def marker=id.toLowerCase().tokenize('_').find{it in ['cd3','cd11c','ly6g']}?:'other'
 def mask=new File(root,mode+'/'+id+(useRoi?'.roi':'.png'))
 if(useRoi && !one && !mask.isFile()){
  log << "SKIP $id missing $mask\n"
  skipped++
  continue
 }
 // Resolve each key independently. Per-run overrides are applied last.
 def cfg=keys.collectEntries{k->[(k):settings[id+'.'+k]?:settings[marker+'.'+k]?:settings[k]]}
 cfg.putAll(edit)
 def values=keys.collect{k->cfg[k]}
 log << "PARAMS\t$id\t"+keys.collect{k->"$k=${cfg[k]}"}.join(' ')+'\n'
 try{
  if(!mask.isFile())throw new IOException("Missing input: $mask")
  // Compare both files within this run. Report duplicates without suppressing results.
  def sig=digest(file)+digest(mask)
  def dup=seen[sig]?:''
  def dir=new File(out,id)
  if(!dir.mkdir())throw new IOException('Duplicate stem or folder error')
  def result=Screen.measure(file,mask,dir,cfg)
  csv << [quote(id),marker,quote(dup),result.join(','),values.join(','),mode].join(',')+'\n'
  seen[sig]=seen[sig]?:id
  ok++
  log << "OK \t$id\t$sig\tactual_channel=${result[2]}\n"
  println "OK $id ${result.join(',')}"
 }catch(Exception e){
  log << "ERROR $id $e\n"
  e.printStackTrace()
 }
}
def message="Mode: $mode   Completed: $ok   Skipped: $skipped   Errors: ${jobs.size()-ok-skipped}\n$out"
log << message+'\n'
println message
if(!cli)IJ.showMessage(message.toString())
if(cli)System.exit(ok>0 && ok+skipped==jobs.size()?0:1)
