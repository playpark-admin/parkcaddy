package app.playpark.parkcaddy;

import java.util.Arrays;

/**
 * Registers a new depth frame against the SAME currently qualified grid centers.
 * Only the change in height is fitted; absolute elevation and terrain slope never
 * enter the fit. Saved heights, unconstrained extrapolation and old fits are forbidden.
 */
final class AngleAlignment {
  private static final int LIMIT=2048, MIN=12;
  private static final double MAX_SHIFT=.045, MAX_TILT=.018;
  private final float[] xs=new float[LIMIT],zs=new float[LIMIT],ds=new float[LIMIT],work=new float[LIMIT];
  private int count;
  private double cx,cz,offset,gx,gz,xx,zz,xz,det,loX,hiX,loZ,hiZ;
  private boolean ready;
  int adjusted;

  // Project an AR anchor's orientation onto the vertical rotation subgroup.
  // Preserve yaw in the same frame used for sampling, projection and resume.
  static float[] uprightRotation(float[] q) {
    double norm=Math.hypot(q[1],q[3]);
    if(!Double.isFinite(norm)||norm<.5)throw new IllegalArgumentException("Invalid ground orientation");
    return new float[]{0,(float)(q[1]/norm),0,(float)(q[3]/norm)};
  }
  void clear(){count=adjusted=0;ready=false;}

  // At most one pair per cell. The caller checks the datum, live state and view change.
  void pair(float x,float z,float observed,float known,float scatter){
    if(count>=LIMIT||!Float.isFinite(x)||!Float.isFinite(z)||!Float.isFinite(observed)
        ||!Float.isFinite(known)||!(scatter>=0&&scatter<=.015f))return;
    double r=Math.hypot(x,z);
    if(r<.5||r>6)return;
    xs[count]=x;zs[count]=z;ds[count++]=observed-known;
  }
  boolean fit(){
    ready=false;
    if(count<MIN)return false;
    System.arraycopy(ds,0,work,0,count);
    Arrays.sort(work,0,count);
    float center=work[count/2];
    if(Math.abs(center)>MAX_SHIFT)return false;
    int n=0;
    for(int i=0;i<count;i++){
      if(Math.abs(ds[i]-center)>.035f||Math.abs(ds[i])>.055f)continue;
      xs[n]=xs[i];zs[n]=zs[i];ds[n++]=ds[i];
    }
    if(n<MIN||n*4<count*3||!solve(n))return false;
    // Trim isolated height changes and fit again; require 75% of all trusted overlaps.
    int kept=0;
    for(int i=0;i<n;i++){
      if(Math.abs(ds[i]-delta(xs[i],zs[i]))>.014)continue;
      xs[kept]=xs[i];zs[kept]=zs[i];ds[kept++]=ds[i];
    }
    if(kept<MIN||kept*4<count*3||!solve(kept)||Math.hypot(gx,gz)>MAX_TILT)return false;
    double error=0,raw=0;
    for(int i=0;i<kept;i++){
      double a=delta(xs[i],zs[i]),e=ds[i]-a;
      if(Math.abs(a)>MAX_SHIFT)return false;
      error+=e*e;raw+=(double)ds[i]*ds[i];
    }
    // Ignore tiny changes or an incoherent residual field.
    return ready=raw>=kept*.005*.005&&error<=kept*.009*.009&&error<=.35*raw;
  }
  private boolean solve(int n){
    cx=cz=offset=xx=zz=xz=det=0;
    loX=loZ=Double.POSITIVE_INFINITY;hiX=hiZ=Double.NEGATIVE_INFINITY;
    for(int i=0;i<n;i++){
      cx+=xs[i];cz+=zs[i];offset+=ds[i];
      loX=Math.min(loX,xs[i]);hiX=Math.max(hiX,xs[i]);
      loZ=Math.min(loZ,zs[i]);hiZ=Math.max(hiZ,zs[i]);
    }
    cx/=n;cz/=n;offset/=n;
    double xd=0,zd=0;
    for(int i=0;i<n;i++){
      double x=xs[i]-cx,z=zs[i]-cz,d=ds[i]-offset;
      xx+=x*x;zz+=z*z;xz+=x*z;xd+=x*d;zd+=z*d;
    }
    xx/=n;zz/=n;xz/=n;xd/=n;zd/=n;
    det=xx*zz-xz*xz;
    // Both principal axes must have useful support, including diagonal strips.
    if(det<.0324*(xx+zz))return false;
    if(!(det>0))return false;
    gx=(xd*zz-zd*xz)/det;gz=(zd*xx-xd*xz)/det;
    return true;
  }
  private double delta(float x,float z){return offset+gx*(x-cx)+gz*(z-cz);}

  // Corrections require an independently live observation of this exact key.
  // A local change or foreground object that disagrees with the fit is left
  // untouched for the normal disagreement / revalidation logic to handle.
  float align(float x,float z,float observed,float known){
    if(!ready||x<loX||x>hiX||z<loZ||z>hiZ||!Float.isFinite(known))return observed;
    double a=x-cx,b=z-cz;
    if(a*a*zz+b*b*xx-2*a*b*xz>6*det)return observed;
    double d=delta(x,z);
    if(!Double.isFinite(d)||Math.abs(d)>MAX_SHIFT||Math.abs(observed-known)>.055
        ||Math.abs(observed-known-d)>.018||Math.abs(d)<.003)return observed;
    float corrected=(float)(observed-d);
    if(!Float.isFinite(corrected)||Math.abs(corrected)>2)return observed;
    adjusted++;
    return corrected;
  }
}
