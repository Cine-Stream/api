package com.example.cinestream.armazenamento;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@ExtendWith(MockitoExtension.class)
class ArmazenamentoS3ServiceTest {

    @Mock
    private S3Client s3Client;

    private S3Properties properties;
    private ArmazenamentoS3Service service;

    @BeforeEach
    void configurar() {
        properties = new S3Properties();
        properties.setBucket("bucket-teste");
        service = new ArmazenamentoS3Service(s3Client, properties);
    }

    @Test
    void enviaConteudoEUsaMetadadosInformados() {
        byte[] conteudo = "imagem".getBytes();

        service.enviar("arquivos/abc", conteudo, "image/png");

        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(request.capture(), any(RequestBody.class));
        assertEquals("bucket-teste", request.getValue().bucket());
        assertEquals("arquivos/abc", request.getValue().key());
        assertEquals("image/png", request.getValue().contentType());
    }

    @Test
    void mapeiaNegacaoDePermissaoDuranteUpload() {
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(erroS3(403, "AccessDenied"));

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> service.enviar("arquivos/abc", new byte[] {1}, "text/plain"));

        assertEquals(HttpStatus.FORBIDDEN, erro.getStatusCode());
    }

    @Test
    void converteFalhaDeConexaoDuranteUploadEm502() {
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(SdkClientException.create("connection timeout"));

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> service.enviar("arquivos/abc", new byte[] {1}, "text/plain"));

        assertEquals(HttpStatus.BAD_GATEWAY, erro.getStatusCode());
    }

    @Test
    void removeObjetoExistente() {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder().build());
        when(s3Client.deleteObject(any(DeleteObjectRequest.class))).thenReturn(DeleteObjectResponse.builder().build());

        service.removerArquivo("arquivos/abc");

        verify(s3Client).headObject(any(HeadObjectRequest.class));
        verify(s3Client).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void informa404AoRemoverObjetoAusente() {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenThrow(erroS3(404, "NotFound"));

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> service.removerArquivo("arquivos/ausente"));

        assertEquals(HttpStatus.NOT_FOUND, erro.getStatusCode());
        verify(s3Client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void mapeiaNegacaoDePermissaoAoRemover() {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenThrow(erroS3(403, "AccessDenied"));

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> service.removerArquivo("arquivos/abc"));

        assertEquals(HttpStatus.FORBIDDEN, erro.getStatusCode());
        verify(s3Client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void baixaBytesETipoDeConteudo() {
        byte[] conteudo = "arquivo".getBytes();
        GetObjectResponse resposta = GetObjectResponse.builder().contentType("text/plain").build();
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(resposta, conteudo));

        ArmazenamentoS3Service.ArquivoS3 arquivo = service.baixar("arquivos/abc");

        assertArrayEquals(conteudo, arquivo.conteudo());
        assertEquals("text/plain", arquivo.contentType());
        verify(s3Client).getObjectAsBytes(any(GetObjectRequest.class));
    }

    @Test
    void converteObjetoAusenteEm404NoDownload() {
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(erroS3(404, "NoSuchKey"));

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> service.baixar("arquivos/ausente"));

        assertEquals(HttpStatus.NOT_FOUND, erro.getStatusCode());
    }

    @Test
    void mapeiaNegacaoDePermissaoNoDownload() {
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class))).thenThrow(erroS3(403, "AccessDenied"));

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> service.baixar("arquivos/abc"));

        assertEquals(HttpStatus.FORBIDDEN, erro.getStatusCode());
    }

    @Test
    void converteFalhaDeConexaoEm502() {
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(SdkClientException.create("connection failed"));

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> service.baixar("arquivos/abc"));

        assertEquals(HttpStatus.BAD_GATEWAY, erro.getStatusCode());
    }

    private S3Exception erroS3(int status, String codigo) {
        return (S3Exception) S3Exception.builder()
                .message(codigo)
                .statusCode(status)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(codigo).build())
                .build();
    }
}
