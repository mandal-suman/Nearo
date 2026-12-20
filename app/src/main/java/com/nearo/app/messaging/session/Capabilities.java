package com.nearo.app.messaging.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Objects;

/**
 * Authenticated peer capability advertisement and deterministic negotiation (ADR-0001).
 *
 * <p>Wire payload layout (big-endian, carried inside {@code FrameType.CAPABILITIES} after Noise
 * {@code XX} split):
 * <pre>
 *   u8       capVersion              (must be 0x01)
 *   u8       minProtocolVersion      (>= 1, <= maxProtocolVersion)
 *   u8       maxProtocolVersion      (>= minProtocolVersion)
 *   u8       minSecurityProfile      (>= 1)
 *   u16      maxFrameBytes           (>= 512, <= 65535)
 *   u8       mandatoryFeatureCount   (0..16)
 *   u16[M]   mandatoryFeatures       (strictly ascending unique)
 *   u8       optionalFeatureCount    (0..32)
 *   u16[O]   optionalFeatures        (strictly ascending unique, disjoint from mandatory)
 *   u8       transportCount          (0..8)
 *   u8[T]    supportedTransports     (strictly ascending unique, >= 1)
 * </pre>
 */
public final class Capabilities {

    public static final class SessionCapabilities {
        private final int negotiatedProtocolVersion;
        private final int activeSecurityProfile;
        private final int maxFrameBytes;
        private final int[] activeOptionalFeatures;
        private final int[] commonTransports;
        private final boolean legacyFallback;

        public SessionCapabilities(
                int negotiatedProtocolVersion,
                int activeSecurityProfile,
                int maxFrameBytes,
                @NonNull int[] activeOptionalFeatures,
                @NonNull int[] commonTransports,
                boolean legacyFallback) {
            this.negotiatedProtocolVersion = negotiatedProtocolVersion;
            this.activeSecurityProfile = activeSecurityProfile;
            this.maxFrameBytes = maxFrameBytes;
            this.activeOptionalFeatures = Arrays.copyOf(activeOptionalFeatures, activeOptionalFeatures.length);
            this.commonTransports = Arrays.copyOf(commonTransports, commonTransports.length);
            this.legacyFallback = legacyFallback;
        }

        public static SessionCapabilities legacyBaseline() {
            return new SessionCapabilities(
                    ProtocolConstants.PROTOCOL_VERSION & 0xFF,
                    ProtocolConstants.SECURITY_PROFILE_BASELINE_NOISE_XX & 0xFF,
                    ProtocolConstants.MAX_FRAME_BYTES,
                    new int[0],
                    new int[]{ProtocolConstants.TRANSPORT_BLE_GATT},
                    true);
        }

        public int getNegotiatedProtocolVersion() {
            return negotiatedProtocolVersion;
        }

        public int getActiveSecurityProfile() {
            return activeSecurityProfile;
        }

        public int getMaxFrameBytes() {
            return maxFrameBytes;
        }

        @NonNull
        public int[] getActiveOptionalFeatures() {
            return Arrays.copyOf(activeOptionalFeatures, activeOptionalFeatures.length);
        }

        @NonNull
        public int[] getCommonTransports() {
            return Arrays.copyOf(commonTransports, commonTransports.length);
        }

        public boolean isLegacyFallback() {
            return legacyFallback;
        }

        public boolean hasFeature(int featureId) {
            return Arrays.binarySearch(activeOptionalFeatures, featureId) >= 0;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof SessionCapabilities)) return false;
            SessionCapabilities that = (SessionCapabilities) o;
            return negotiatedProtocolVersion == that.negotiatedProtocolVersion
                    && activeSecurityProfile == that.activeSecurityProfile
                    && maxFrameBytes == that.maxFrameBytes
                    && legacyFallback == that.legacyFallback
                    && Arrays.equals(activeOptionalFeatures, that.activeOptionalFeatures)
                    && Arrays.equals(commonTransports, that.commonTransports);
        }

        @Override
        public int hashCode() {
            int result = Objects.hash(
                    negotiatedProtocolVersion, activeSecurityProfile, maxFrameBytes, legacyFallback);
            result = 31 * result + Arrays.hashCode(activeOptionalFeatures);
            result = 31 * result + Arrays.hashCode(commonTransports);
            return result;
        }
    }

    private final int capVersion;
    private final int minProtocolVersion;
    private final int maxProtocolVersion;
    private final int minSecurityProfile;
    private final int maxFrameBytes;
    private final int[] mandatoryFeatures;
    private final int[] optionalFeatures;
    private final int[] supportedTransports;

    public Capabilities(
            int capVersion,
            int minProtocolVersion,
            int maxProtocolVersion,
            int minSecurityProfile,
            int maxFrameBytes,
            @NonNull int[] mandatoryFeatures,
            @NonNull int[] optionalFeatures,
            @NonNull int[] supportedTransports) {
        this.capVersion = capVersion;
        this.minProtocolVersion = minProtocolVersion;
        this.maxProtocolVersion = maxProtocolVersion;
        this.minSecurityProfile = minSecurityProfile;
        this.maxFrameBytes = maxFrameBytes;
        this.mandatoryFeatures = Arrays.copyOf(mandatoryFeatures, mandatoryFeatures.length);
        this.optionalFeatures = Arrays.copyOf(optionalFeatures, optionalFeatures.length);
        this.supportedTransports = Arrays.copyOf(supportedTransports, supportedTransports.length);
        Outcome<Void> validation = validate(this);
        if (validation.isFailure()) {
            throw new IllegalArgumentException(validation.getMessage());
        }
    }

    /**
     * Default v1.1 capabilities compatible with baseline Noise XX peers under ADR-0001 Option A.
     */
    @NonNull
    public static Capabilities defaultV1_1() {
        return new Capabilities(
                ProtocolConstants.CAPABILITIES_VERSION & 0xFF,
                ProtocolConstants.PROTOCOL_VERSION & 0xFF,
                ProtocolConstants.PROTOCOL_VERSION & 0xFF,
                ProtocolConstants.SECURITY_PROFILE_BASELINE_NOISE_XX & 0xFF,
                ProtocolConstants.MAX_FRAME_BYTES,
                new int[0],
                new int[]{ProtocolConstants.FEATURE_CAPABILITY_NEGOTIATION_V1},
                new int[]{ProtocolConstants.TRANSPORT_BLE_GATT});
    }

    public int getCapVersion() {
        return capVersion;
    }

    public int getMinProtocolVersion() {
        return minProtocolVersion;
    }

    public int getMaxProtocolVersion() {
        return maxProtocolVersion;
    }

    public int getMinSecurityProfile() {
        return minSecurityProfile;
    }

    public int getMaxFrameBytes() {
        return maxFrameBytes;
    }

    @NonNull
    public int[] getMandatoryFeatures() {
        return Arrays.copyOf(mandatoryFeatures, mandatoryFeatures.length);
    }

    @NonNull
    public int[] getOptionalFeatures() {
        return Arrays.copyOf(optionalFeatures, optionalFeatures.length);
    }

    @NonNull
    public int[] getSupportedTransports() {
        return Arrays.copyOf(supportedTransports, supportedTransports.length);
    }

    public boolean supportsFeature(int featureId) {
        return Arrays.binarySearch(mandatoryFeatures, featureId) >= 0
                || Arrays.binarySearch(optionalFeatures, featureId) >= 0;
    }

    @NonNull
    public static Outcome<byte[]> encode(@NonNull Capabilities caps) {
        Outcome<Void> valid = validate(caps);
        if (valid.isFailure()) {
            return Outcome.failure(valid.getError(), valid.getMessage());
        }
        int totalBytes = 6
                + 1 + (caps.mandatoryFeatures.length * 2)
                + 1 + (caps.optionalFeatures.length * 2)
                + 1 + caps.supportedTransports.length;
        if (totalBytes > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "capabilities_too_large");
        }
        ByteBuffer buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.BIG_ENDIAN);
        buf.put((byte) (caps.capVersion & 0xFF));
        buf.put((byte) (caps.minProtocolVersion & 0xFF));
        buf.put((byte) (caps.maxProtocolVersion & 0xFF));
        buf.put((byte) (caps.minSecurityProfile & 0xFF));
        buf.putShort((short) (caps.maxFrameBytes & 0xFFFF));

        buf.put((byte) (caps.mandatoryFeatures.length & 0xFF));
        for (int f : caps.mandatoryFeatures) {
            buf.putShort((short) (f & 0xFFFF));
        }

        buf.put((byte) (caps.optionalFeatures.length & 0xFF));
        for (int f : caps.optionalFeatures) {
            buf.putShort((short) (f & 0xFFFF));
        }

        buf.put((byte) (caps.supportedTransports.length & 0xFF));
        for (int t : caps.supportedTransports) {
            buf.put((byte) (t & 0xFF));
        }
        return Outcome.success(buf.array());
    }

    @NonNull
    public static Outcome<Capabilities> decode(@Nullable byte[] payload) {
        if (payload == null || payload.length < 9) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "capabilities_truncated");
        }
        if (payload.length > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "capabilities_too_large");
        }
        ByteBuffer buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        int capVersion = buf.get() & 0xFF;
        if (capVersion != (ProtocolConstants.CAPABILITIES_VERSION & 0xFF)) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "unsupported_capabilities_version");
        }
        int minProto = buf.get() & 0xFF;
        int maxProto = buf.get() & 0xFF;
        int minProfile = buf.get() & 0xFF;
        int maxFrameBytes = buf.getShort() & 0xFFFF;

        int mandatoryCount = buf.get() & 0xFF;
        if (mandatoryCount > ProtocolConstants.MAX_MANDATORY_FEATURES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "too_many_mandatory_features");
        }
        if (buf.remaining() < mandatoryCount * 2 + 2) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "capabilities_truncated_mandatory");
        }
        int[] mandatory = new int[mandatoryCount];
        for (int i = 0; i < mandatoryCount; i++) {
            mandatory[i] = buf.getShort() & 0xFFFF;
        }

        int optionalCount = buf.get() & 0xFF;
        if (optionalCount > ProtocolConstants.MAX_OPTIONAL_FEATURES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "too_many_optional_features");
        }
        if (buf.remaining() < optionalCount * 2 + 1) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "capabilities_truncated_optional");
        }
        int[] optional = new int[optionalCount];
        for (int i = 0; i < optionalCount; i++) {
            optional[i] = buf.getShort() & 0xFFFF;
        }

        int transportCount = buf.get() & 0xFF;
        if (transportCount > ProtocolConstants.MAX_SUPPORTED_TRANSPORTS) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "too_many_transports");
        }
        if (buf.remaining() != transportCount) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "capabilities_length_mismatch");
        }
        int[] transports = new int[transportCount];
        for (int i = 0; i < transportCount; i++) {
            transports[i] = buf.get() & 0xFF;
        }

        Outcome<Void> validation = validateFields(
                capVersion, minProto, maxProto, minProfile, maxFrameBytes,
                mandatory, optional, transports);
        if (validation.isFailure()) {
            return Outcome.failure(validation.getError(), validation.getMessage());
        }
        return Outcome.success(new Capabilities(
                capVersion, minProto, maxProto, minProfile, maxFrameBytes,
                mandatory, optional, transports));
    }

    /**
     * Deterministically computes the negotiated session parameters for both peers.
     * Rejects version mismatches, unsupported mandatory features, missing common transports, and
     * security profile downgrades.
     */
    @NonNull
    public static Outcome<SessionCapabilities> negotiate(
            @NonNull Capabilities local,
            @NonNull Capabilities remote) {
        Objects.requireNonNull(local);
        Objects.requireNonNull(remote);

        int requiredMinProto = Math.max(local.minProtocolVersion, remote.minProtocolVersion);
        int negotiatedProto = Math.min(local.maxProtocolVersion, remote.maxProtocolVersion);
        if (negotiatedProto < requiredMinProto) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "protocol_version_mismatch");
        }

        int negotiatedMaxFrame = Math.min(local.maxFrameBytes, remote.maxFrameBytes);
        if (negotiatedMaxFrame < ProtocolConstants.MIN_NEGOTIATED_FRAME_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "max_frame_too_small");
        }

        for (int required : remote.mandatoryFeatures) {
            if (!local.supportsFeature(required)) {
                return Outcome.failure(ErrorCode.CAPABILITY_MISMATCH, "unsupported_remote_mandatory_feature");
            }
        }
        for (int required : local.mandatoryFeatures) {
            if (!remote.supportsFeature(required)) {
                return Outcome.failure(ErrorCode.CAPABILITY_MISMATCH, "missing_local_mandatory_feature");
            }
        }

        int requiredMinProfile = Math.max(local.minSecurityProfile, remote.minSecurityProfile);
        int activeProfile = requiredMinProfile;
        // Both peers must support the selected profile (in v1.1, baseline 0x01 is the only defined
        // profile; future profiles must be matched through explicit profile capability checks).
        if (activeProfile != (ProtocolConstants.SECURITY_PROFILE_BASELINE_NOISE_XX & 0xFF)) {
            return Outcome.failure(ErrorCode.CAPABILITY_MISMATCH, "unsupported_security_profile");
        }

        int[] commonTransports = intersectSorted(local.supportedTransports, remote.supportedTransports);
        if (commonTransports.length == 0) {
            return Outcome.failure(ErrorCode.CAPABILITY_MISMATCH, "no_common_transport");
        }

        int[] localAll = unionSorted(local.mandatoryFeatures, local.optionalFeatures);
        int[] remoteAll = unionSorted(remote.mandatoryFeatures, remote.optionalFeatures);
        int[] activeFeatures = intersectSorted(localAll, remoteAll);

        return Outcome.success(new SessionCapabilities(
                negotiatedProto,
                activeProfile,
                negotiatedMaxFrame,
                activeFeatures,
                commonTransports,
                false));
    }

    @NonNull
    private static Outcome<Void> validate(@NonNull Capabilities c) {
        return validateFields(
                c.capVersion, c.minProtocolVersion, c.maxProtocolVersion,
                c.minSecurityProfile, c.maxFrameBytes,
                c.mandatoryFeatures, c.optionalFeatures, c.supportedTransports);
    }

    @NonNull
    private static Outcome<Void> validateFields(
            int capVersion,
            int minProto,
            int maxProto,
            int minProfile,
            int maxFrameBytes,
            int[] mandatory,
            int[] optional,
            int[] transports) {
        if (capVersion != (ProtocolConstants.CAPABILITIES_VERSION & 0xFF)) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "unsupported_capabilities_version");
        }
        if (minProto < 1 || minProto > 0xFF || maxProto < minProto || maxProto > 0xFF) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_protocol_range");
        }
        if (minProfile < 1 || minProfile > 0xFF) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_security_profile");
        }
        if (maxFrameBytes < ProtocolConstants.MIN_NEGOTIATED_FRAME_BYTES || maxFrameBytes > 0xFFFF) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_max_frame_bytes");
        }
        if (mandatory.length > ProtocolConstants.MAX_MANDATORY_FEATURES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "too_many_mandatory_features");
        }
        if (optional.length > ProtocolConstants.MAX_OPTIONAL_FEATURES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "too_many_optional_features");
        }
        if (transports.length == 0 || transports.length > ProtocolConstants.MAX_SUPPORTED_TRANSPORTS) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_transport_count");
        }
        if (!isStrictlyAscendingInRange(mandatory, 0, 0xFFFF)) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "unsorted_or_duplicate_mandatory");
        }
        if (!isStrictlyAscendingInRange(optional, 0, 0xFFFF)) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "unsorted_or_duplicate_optional");
        }
        if (!isStrictlyAscendingInRange(transports, 1, 0xFF)) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "unsorted_or_duplicate_transports");
        }
        if (intersectSorted(mandatory, optional).length != 0) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "overlapping_feature_sets");
        }
        return Outcome.success(null);
    }

    private static boolean isStrictlyAscendingInRange(int[] values, int min, int max) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] < min || values[i] > max) {
                return false;
            }
            if (i > 0 && values[i] <= values[i - 1]) {
                return false;
            }
        }
        return true;
    }

    private static int[] intersectSorted(int[] a, int[] b) {
        int[] buf = new int[Math.min(a.length, b.length)];
        int i = 0, j = 0, k = 0;
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                buf[k++] = a[i++];
                j++;
            } else if (a[i] < b[j]) {
                i++;
            } else {
                j++;
            }
        }
        return Arrays.copyOf(buf, k);
    }

    private static int[] unionSorted(int[] a, int[] b) {
        int[] buf = new int[a.length + b.length];
        int i = 0, j = 0, k = 0;
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                buf[k++] = a[i++];
                j++;
            } else if (a[i] < b[j]) {
                buf[k++] = a[i++];
            } else {
                buf[k++] = b[j++];
            }
        }
        while (i < a.length) buf[k++] = a[i++];
        while (j < b.length) buf[k++] = b[j++];
        return Arrays.copyOf(buf, k);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Capabilities)) return false;
        Capabilities that = (Capabilities) o;
        return capVersion == that.capVersion
                && minProtocolVersion == that.minProtocolVersion
                && maxProtocolVersion == that.maxProtocolVersion
                && minSecurityProfile == that.minSecurityProfile
                && maxFrameBytes == that.maxFrameBytes
                && Arrays.equals(mandatoryFeatures, that.mandatoryFeatures)
                && Arrays.equals(optionalFeatures, that.optionalFeatures)
                && Arrays.equals(supportedTransports, that.supportedTransports);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(
                capVersion, minProtocolVersion, maxProtocolVersion, minSecurityProfile, maxFrameBytes);
        result = 31 * result + Arrays.hashCode(mandatoryFeatures);
        result = 31 * result + Arrays.hashCode(optionalFeatures);
        result = 31 * result + Arrays.hashCode(supportedTransports);
        return result;
    }
}
