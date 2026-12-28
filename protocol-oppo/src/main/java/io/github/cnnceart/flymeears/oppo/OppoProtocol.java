package io.github.cnnceart.flymeears.oppo;

/** OPPO Enco 0xAA 协议中 {@code OppoWireCodec} 未收录的命令号与固定取值。 */
public final class OppoProtocol {
    private OppoProtocol() {
    }

    public static final int QUERY_EAR_STATUS = 0x0109;
    public static final int EAR_STATUS_RESPONSE = 0x8109;
    public static final int QUERY_EQ_MODE = 0x010F;
    public static final int EQ_MODE_RESPONSE = 0x810F;
    public static final int SET_EQ_MODE = 0x0406;
    public static final int SET_EQ_MODE_ACK = 0x8406;
    public static final int EQ_MODE_CHANGED = 0x0504;
    public static final int QUERY_CODEC = 0x0114;
    public static final int CODEC_RESPONSE = 0x8114;
    public static final int SET_CODEC_ACK = 0x841A;
    public static final int QUERY_CODEC_LIST = 0x0123;
    public static final int CODEC_LIST_RESPONSE = 0x8123;
    public static final int QUERY_MULTI_CONNECT = 0x0112;
    public static final int MULTI_CONNECT_RESPONSE = 0x8112;
    public static final int SET_FIND_MODE = 0x0400;
    public static final int SET_FIND_MODE_ACK = 0x8400;
    public static final int SET_ANC_ACK = 0x8404;
    public static final int SET_FEATURE_ACK = 0x8403;
    public static final int SET_HEARING_PROFILE_ACK = 0x8411;
    public static final int SET_HEARING_CURVE_ACK = 0x840E;

    /** 0x0204 主动上报类型。 */
    public static final int REPORT_BATTERY = 0x01;
    public static final int REPORT_WEAR = 0x02;
    public static final int REPORT_ANC = 0x03;

    /** 0x0109 / 0x0204(02) 的组件编号。 */
    public static final int COMPONENT_LEFT = 0x01;
    public static final int COMPONENT_RIGHT = 0x02;
    public static final int COMPONENT_CASE = 0x03;

    /** Enco X2 实测组件状态值：4=在盒、5=出盒未戴、7=佩戴中。 */
    public static final int EAR_IN_CASE = 4;
    public static final int EAR_OUT_OF_CASE = 5;
    public static final int EAR_WEARING = 7;
}
