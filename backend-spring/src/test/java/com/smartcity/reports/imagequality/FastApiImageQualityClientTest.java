package com.smartcity.reports.imagequality;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class FastApiImageQualityClientTest {
    @Test void sendsMultipartAndMapsJsonReject() throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress(0),0);
        server.createContext("/internal/v1/images/normalize-and-check", exchange->{
            assertEquals("POST",exchange.getRequestMethod()); assertEquals("secret",exchange.getRequestHeaders().getFirst("X-Internal-Api-Key"));
            byte[] request=exchange.getRequestBody().readAllBytes(); assertTrue(new String(request,StandardCharsets.ISO_8859_1).contains("CITIZEN_BEFORE")); assertTrue(new String(request,StandardCharsets.ISO_8859_1).contains("raw"));
            byte[] response="{\"decision\":\"REJECT\",\"qualityScore\":0,\"message\":\"Rejected\",\"context\":\"CITIZEN_BEFORE\",\"issues\":[],\"metrics\":{}}".getBytes(StandardCharsets.UTF_8); exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,response.length);exchange.getResponseBody().write(response);exchange.close();});
        server.start(); try { var p=new ImageQualityProperties("http://127.0.0.1:"+server.getAddress().getPort(),true,"secret",Duration.ofSeconds(1),Duration.ofSeconds(2)); var client=new FastApiImageQualityClient(RestClient.builder(),p,new ObjectMapper()); var result=client.normalizeAndCheck(new byte[]{1,2,3},"raw",null,ImageQualityContext.CITIZEN_BEFORE,"ROAD_DAMAGE"); assertTrue(result.isRejected());assertNull(result.normalizedImage()); } finally {server.stop(0);}
    }
}
