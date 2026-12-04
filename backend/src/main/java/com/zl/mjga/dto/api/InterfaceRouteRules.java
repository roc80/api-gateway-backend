package com.zl.mjga.dto.api;

/**
 * 接口"HTTP 方法 + 路径"的格式规则。
 *
 * <p>网关按字面值精确匹配已注册的方法与路径，所以写进库的值必须是网关能匹配到的形式； 路径还必须留在站内：以 {@code //} 开头的路径是"网络路径引用"，HTTP
 * 客户端会把它解析到另一台主机。
 *
 * @author roc
 * @since 2026/12/5
 */
public final class InterfaceRouteRules {

    /** 网关支持路由的 HTTP 方法（大写） */
    public static final String HTTP_METHOD_PATTERN = "GET|POST|PUT|DELETE|PATCH";

    public static final String HTTP_METHOD_MESSAGE = "HTTP请求方法仅支持 GET/POST/PUT/DELETE/PATCH";

    /** 以单个 / 开头，仅含字母数字、斜杠、下划线和中划线 */
    public static final String PATH_PATTERN = "^/(?!/)[a-zA-Z0-9/_-]{1,254}$";

    public static final String PATH_MESSAGE = "请求路径需以单个/开头，仅含字母数字、斜杠、下划线和中划线";

    private InterfaceRouteRules() {}
}
