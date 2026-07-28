package com.smartcity.reports.imagequality;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ImageQualityMultipartResponseParserTest {
    private final ImageQualityMultipartResponseParser parser = new ImageQualityMultipartResponseParser(new ObjectMapper());

    @Test void parsesPassBinaryJpegWithDynamicBoundary() {
        String boundary = "b-" + UUID.randomUUID(); byte[] jpeg = {(byte)0xff,(byte)0xd8,(byte)0xff,0,1,(byte)0xff,(byte)0xd9};
        var parsed = parser.parse(new ByteArrayInputStream(body(boundary, json("PASS"), jpeg)), "multipart/mixed; boundary=" + boundary, 10_000, 100);
        assertEquals("PASS", parsed.result().decision()); assertArrayEquals(jpeg, parsed.normalizedImage());
    }
    @Test void parsesWarningAndImageBeforeResult() {
        String b="b-"+UUID.randomUUID(); byte[] jpeg={(byte)0xff,(byte)0xd8,(byte)0xff,0};
        var parsed=parser.parse(new ByteArrayInputStream(body(b, json("WARNING"), jpeg, true)), "multipart/mixed; boundary="+b,10_000,100);
        assertEquals("WARNING",parsed.result().decision());
    }
    @Test void rejectsMissingBoundaryAndWrongContentType() { assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(new byte[0]),null,100,100)); assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(new byte[0]),"application/json",100,100)); }
    @Test void rejectsMissingImageFakeJpegRejectJsonAndOversize() {
        String b="x"; assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(body(b,json("PASS"),null)),"multipart/mixed; boundary=x",1000,100));
        assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(body(b,json("REJECT"),new byte[]{-1,-40,-1})),"multipart/mixed; boundary=x",1000,100));
        assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(body(b,json("PASS"),new byte[101])),"multipart/mixed; boundary=x",1000,100));
    }
    @Test void rejectsDuplicateAndUnknownParts() {
        String b="dup"; byte[] jpeg={(byte)0xff,(byte)0xd8,(byte)0xff};
        byte[] duplicated=entity(b,new Part("result","application/json",json("PASS").getBytes(StandardCharsets.UTF_8)),new Part("result","application/json",json("PASS").getBytes(StandardCharsets.UTF_8)),new Part("normalizedImage","image/jpeg",jpeg));
        assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(duplicated),"multipart/mixed; boundary="+b,10_000,100));
        byte[] unknown=entity(b,new Part("unexpectedPart","text/plain","x".getBytes(StandardCharsets.UTF_8)));
        assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(unknown),"multipart/mixed; boundary="+b,10_000,100));
    }
    @Test void rejectsMalformedBoundaryJsonAndMime() {
        String b="real"; byte[] jpeg={(byte)0xff,(byte)0xd8,(byte)0xff};
        assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(body(b,"{",jpeg)),"multipart/mixed; boundary="+b,10_000,100));
        assertThrows(InvalidImageQualityResponseException.class,()->parser.parse(new ByteArrayInputStream(body(b,json("PASS"),jpeg)),"multipart/mixed; boundary=wrong",10_000,100));
    }
    private static byte[] entity(String boundary,Part... parts){java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();try{for(Part part:parts){out.write(("--"+boundary+"\r\nContent-Type: "+part.contentType+"\r\nContent-Disposition: form-data; name=\""+part.name+"\""+("normalizedImage".equals(part.name)?"; filename=\"normalized.jpg\"":"")+"\r\n\r\n").getBytes(StandardCharsets.UTF_8));out.write(part.body);out.write("\r\n".getBytes(StandardCharsets.US_ASCII));}out.write(("--"+boundary+"--\r\n").getBytes(StandardCharsets.US_ASCII));}catch(java.io.IOException e){throw new AssertionError(e);}return out.toByteArray();}
    private record Part(String name,String contentType,byte[] body){}
    private static String json(String decision){return "{\"decision\":\""+decision+"\",\"qualityScore\":80,\"message\":\"ảnh UTF-8\",\"context\":\"CITIZEN_BEFORE\",\"issues\":[],\"metrics\":{}}";}
    private static byte[] body(String b,String json,byte[] jpeg){return body(b,json,jpeg,false);}
    private static byte[] body(String b,String json,byte[] jpeg,boolean imageFirst){String result="--"+b+"\r\nContent-Type: application/json\r\nContent-Disposition: form-data; name=\"result\"\r\n\r\n"+json+"\r\n"; byte[] image=("--"+b+"\r\nContent-Type: image/jpeg\r\nContent-Disposition: form-data; name=\"normalizedImage\"; filename=\"normalized.jpg\"\r\n\r\n").getBytes(StandardCharsets.US_ASCII); byte[] end=("\r\n--"+b+"--\r\n").getBytes(StandardCharsets.US_ASCII); byte[] first=(imageFirst?"":result).getBytes(StandardCharsets.UTF_8); byte[] second=(imageFirst?"\r\n"+result:"").getBytes(StandardCharsets.UTF_8); int n=first.length+(jpeg==null?0:image.length+jpeg.length)+second.length+end.length; byte[] out=new byte[n];int p=0;System.arraycopy(first,0,out,p,first.length);p+=first.length;if(jpeg!=null){System.arraycopy(image,0,out,p,image.length);p+=image.length;System.arraycopy(jpeg,0,out,p,jpeg.length);p+=jpeg.length;}System.arraycopy(second,0,out,p,second.length);p+=second.length;System.arraycopy(end,0,out,p,end.length);return out;}
}
