package btools.router;

import java.util.ArrayList;
import java.util.List;

/** 앱이 회전 안내를 읽는 창구. VoiceHint 의 필드가 패키지 안에서만 보여서 여기서 꺼내 준다. */
public final class RouteHints {
  private RouteHints() {
  }

  /** [트랙 점 번호, 명령, 로터리 출구 번호, 다음 안내까지 거리(m), 회전각] 목록. */
  public static List<int[]> of(OsmTrack track) {
    List<int[]> out = new ArrayList<>();
    if (track == null || track.voiceHints == null) return out;
    for (VoiceHint h : track.voiceHints.list) {
      out.add(new int[]{h.indexInTrack, h.cmd, h.getExitNumber(), (int) Math.round(h.distanceToNext), h.angle == Float.MAX_VALUE ? 0 : Math.round(h.angle)});
    }
    return out;
  }

  public static final int CONTINUE = VoiceHint.C;
  public static final int LEFT = VoiceHint.TL;
  public static final int SLIGHT_LEFT = VoiceHint.TSLL;
  public static final int SHARP_LEFT = VoiceHint.TSHL;
  public static final int RIGHT = VoiceHint.TR;
  public static final int SLIGHT_RIGHT = VoiceHint.TSLR;
  public static final int SHARP_RIGHT = VoiceHint.TSHR;
  public static final int KEEP_LEFT = VoiceHint.KL;
  public static final int KEEP_RIGHT = VoiceHint.KR;
  public static final int U_TURN_LEFT = VoiceHint.TLU;
  public static final int U_TURN_RIGHT = VoiceHint.TRU;
  public static final int U_TURN = VoiceHint.TU;
  public static final int ROUNDABOUT = VoiceHint.RNDB;
  public static final int ROUNDABOUT_LEFT = VoiceHint.RNLB;
  public static final int EXIT_LEFT = VoiceHint.EL;
  public static final int EXIT_RIGHT = VoiceHint.ER;
  public static final int END = VoiceHint.END;
}
