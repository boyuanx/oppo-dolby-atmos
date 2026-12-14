import android.media.*;
public class Probe {
 public static void main(String[] args) {
 MediaCodecList list=new MediaCodecList(1);
 AudioAttributes attrs=new AudioAttributes.Builder().setUsage(1).setContentType(2).build();
 for(String mime:new String[]{"audio/mp4a-latm","audio/ac3","audio/eac3","audio/eac3-joc","audio/ac4"}) {
 System.out.println(mime+" decoder="+list.findDecoderForFormat(MediaFormat.createAudioFormat(mime,48000,2)));
 }
 for(int enc:new int[]{18,6,5}) {
 AudioFormat fmt=new AudioFormat.Builder().setEncoding(enc).setChannelMask(12).setSampleRate(48000).build();
 System.out.println("encoding "+enc+" direct="+AudioTrack.isDirectPlaybackSupported(fmt,attrs));
 }
 }
}
