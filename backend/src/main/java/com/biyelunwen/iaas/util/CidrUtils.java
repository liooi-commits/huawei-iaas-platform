package com.biyelunwen.iaas.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CidrUtils {

    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$"
    );
    private static final Pattern PORT_RANGE_PATTERN = Pattern.compile("^(\\d{1,5})(?:-(\\d{1,5}))?$");

    private CidrUtils() {
    }

    public static boolean isValidIpv4(String ip) {
        return parseIpv4(ip) != null;
    }

    public static boolean isValidCidr(String cidr) {
        return parseCidr(cidr) != null;
    }

    public static boolean isPrivateVpcCidr(String cidr) {
        CidrRange range = parseCidr(cidr);
        if (range == null || range.prefix < 8 || range.prefix > 24) {
            return false;
        }
        return isContained(range, parseCidr("10.0.0.0/8"))
                || isContained(range, parseCidr("172.16.0.0/12"))
                || isContained(range, parseCidr("192.168.0.0/16"));
    }

    public static boolean isSubnetContainedInVpc(String subnetCidr, String vpcCidr) {
        CidrRange sub = parseCidr(subnetCidr);
        CidrRange vpc = parseCidr(vpcCidr);
        if (sub == null || vpc == null) {
            return false;
        }
        return sub.prefix >= vpc.prefix && isContained(sub, vpc);
    }

    public static boolean cidrsOverlap(String cidrA, String cidrB) {
        CidrRange a = parseCidr(cidrA);
        CidrRange b = parseCidr(cidrB);
        if (a == null || b == null) {
            return false;
        }
        return a.network <= b.broadcast && b.network <= a.broadcast;
    }

    public static boolean isValidGatewayInSubnet(String gatewayIp, String subnetCidr) {
        Long ipVal = parseIpv4(gatewayIp);
        CidrRange sub = parseCidr(subnetCidr);
        if (ipVal == null || sub == null) {
            return false;
        }
        if (sub.prefix >= 31) {
            return ipVal >= sub.network && ipVal <= sub.broadcast;
        }
        return ipVal > sub.network && ipVal < sub.broadcast;
    }

    public static boolean isValidPortRange(String protocol, String portRange) {
        if (protocol == null || protocol.isBlank()) {
            return false;
        }
        String proto = protocol.trim().toUpperCase();
        if ("ANY".equals(proto) || "ICMP".equals(proto)) {
            return portRange == null || portRange.isBlank() || "ALL".equalsIgnoreCase(portRange.trim());
        }
        if (!"TCP".equals(proto) && !"UDP".equals(proto)) {
            return false;
        }
        if (portRange == null || portRange.isBlank()) {
            return false;
        }
        String trimmed = portRange.trim();
        if ("ALL".equalsIgnoreCase(trimmed)) {
            return true;
        }
        Matcher matcher = PORT_RANGE_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            return false;
        }
        int min = Integer.parseInt(matcher.group(1));
        int max = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : min;
        return min >= 1 && max <= 65535 && min <= max;
    }

    public static int[] parsePortBounds(String portRange) {
        if (portRange == null || portRange.isBlank() || "ALL".equalsIgnoreCase(portRange.trim())) {
            return new int[]{1, 65535};
        }
        Matcher matcher = PORT_RANGE_PATTERN.matcher(portRange.trim());
        if (!matcher.matches()) {
            return new int[]{1, 65535};
        }
        int min = Integer.parseInt(matcher.group(1));
        int max = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : min;
        return new int[]{min, max};
    }

    private static boolean isContained(CidrRange inner, CidrRange outer) {
        if (inner == null || outer == null) {
            return false;
        }
        return inner.network >= outer.network && inner.broadcast <= outer.broadcast;
    }

    private static Long parseIpv4(String ip) {
        if (ip == null) {
            return null;
        }
        Matcher m = IPV4_PATTERN.matcher(ip.trim());
        if (!m.matches()) {
            return null;
        }
        long result = 0L;
        for (int i = 1; i <= 4; i++) {
            int octet = Integer.parseInt(m.group(i));
            if (octet < 0 || octet > 255) {
                return null;
            }
            result = (result << 8) | octet;
        }
        return result;
    }

    private static CidrRange parseCidr(String cidr) {
        if (cidr == null) {
            return null;
        }
        String[] parts = cidr.trim().split("/");
        if (parts.length != 2) {
            return null;
        }
        Long ip = parseIpv4(parts[0]);
        if (ip == null) {
            return null;
        }
        int prefix;
        try {
            prefix = Integer.parseInt(parts[1]);
        } catch (NumberFormatException ex) {
            return null;
        }
        if (prefix < 0 || prefix > 32) {
            return null;
        }
        long mask = prefix == 0 ? 0L : ((0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL);
        long network = ip & mask;
        // Require canonical network address (no host bits set)
        if (ip != network) {
            return null;
        }
        long broadcast = network | (~mask & 0xFFFFFFFFL);
        return new CidrRange(prefix, network, broadcast);
    }

    private record CidrRange(int prefix, long network, long broadcast) {
    }
}
