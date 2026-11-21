// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import com.google.protobuf.Descriptors;
import com.onedata.runtime.v1.ExecuteEvent;
import com.onedata.runtime.v1.OdExecGrpc;
import com.onedata.runtime.v1.State;
import io.grpc.MethodDescriptor;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

/**
 * The version and sha256 contract of the od execution protocol (D1190, D1192): the proto file, its registration
 * (PROTOCOL) and the constants of {@link OdExecProtocol} agree. The Kyuubi copy runs the same check against the same
 * registered values, so the two ends cannot drift apart silently. Revert items: K6 unregisters the sha256 in
 * OdExecProtocol, K7 its version, K8 changes the proto file without a registration.
 *
 * <p>The last two cases check the generated code against C1 (service and field numbers); they guard the build
 * (protoc plugin, relocation) and have no revert item.
 */
public class OdExecProtocolContractTest {

    private static Path protoRoot() {
        return Paths.get(System.getProperty("od.proto.dir", "proto"));
    }

    private static Properties registration() throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(protoRoot().resolve("od/runtime/v1/PROTOCOL"))) {
            p.load(in);
        }
        return p;
    }

    private static String sha256(Path file) throws IOException, NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    @Test
    public void testTheProtoFileIsTheRegisteredOne() throws Exception {
        Path proto = protoRoot().resolve(OdExecProtocol.PROTO_PATH);
        Assertions.assertEquals(registration().getProperty("sha256"), sha256(proto),
                "od_exec.proto changed without a new registration: C1 changes go to the platform requirement lead "
                        + "first, then PROTOCOL, OdExecProtocol and the Kyuubi copy change together");
    }

    @Test
    public void testTheConstantsAreTheRegistration() throws Exception {
        Properties registration = registration();
        Assertions.assertEquals(registration.getProperty("sha256"), OdExecProtocol.PROTO_SHA256);
        Assertions.assertEquals(Integer.parseInt(registration.getProperty("version")), OdExecProtocol.VERSION);
        Assertions.assertEquals(1, OdExecProtocol.VERSION, "protocol version 1 (batch12-od-collector.md 0)");
        Assertions.assertEquals("od-exec-version", OdExecProtocol.VERSION_HEADER);
    }

    @Test
    public void testTheGeneratedServiceIsC1() {
        List<String> methods = OdExecGrpc.getServiceDescriptor().getMethods().stream()
                .map(MethodDescriptor::getFullMethodName).sorted().collect(Collectors.toList());
        Assertions.assertEquals(List.of("od.runtime.v1.OdExec/Cancel", "od.runtime.v1.OdExec/CloseSession",
                "od.runtime.v1.OdExec/Execute", "od.runtime.v1.OdExec/GetProfile", "od.runtime.v1.OdExec/OpenSession"),
                methods);
        Assertions.assertEquals(MethodDescriptor.MethodType.SERVER_STREAMING, OdExecGrpc.getExecuteMethod().getType());
        Assertions.assertEquals(MethodDescriptor.MethodType.UNARY, OdExecGrpc.getOpenSessionMethod().getType());
    }

    @Test
    public void testTheFieldNumbersOfTheEventAreC1() {
        Descriptors.Descriptor event = ExecuteEvent.getDescriptor();
        Assertions.assertEquals(1, event.findFieldByName("seq").getNumber());
        Assertions.assertEquals(2, event.findFieldByName("fe_ts_ms").getNumber());
        Assertions.assertEquals(10, event.findFieldByName("registered").getNumber());
        Assertions.assertEquals(11, event.findFieldByName("progress").getNumber());
        Assertions.assertEquals(12, event.findFieldByName("result_meta").getNumber());
        Assertions.assertEquals(13, event.findFieldByName("row_batch").getNumber());
        Assertions.assertEquals(14, event.findFieldByName("terminal").getNumber());
        Assertions.assertEquals(4, State.TIMEOUT.getNumber());
        Assertions.assertEquals("od.runtime.v1", event.getFile().getPackage());
    }
}
