package com.example.cinestream.armazenamento;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.example.cinestream.armazenamento.ArmazenamentoS3Service.ArquivoS3;
import com.example.cinestream.common.ApiExceptionHandler;

@ExtendWith(MockitoExtension.class)
class ArquivoS3ControllerTest {

    @Mock
    private ArmazenamentoS3Service armazenamento;

    private S3Properties properties;
    private ArquivoS3Controller controller;
    private MockMvc mockMvc;

    @BeforeEach
    void configurar() {
        properties = new S3Properties();
        properties.setBucket("bucket-teste");
        controller = new ArquivoS3Controller(armazenamento, properties);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
        when(armazenamento.estaConfigurado()).thenReturn(true);
    }

    @Test
    void uploadRetornaChaveUUIDETamanho() {
        MockMultipartFile multipart = new MockMultipartFile(
                "arquivo", "nome-do-cliente.txt", "text/plain", "conteudo".getBytes());

        var resposta = controller.enviar(multipart);

        assertEquals(HttpStatus.CREATED, resposta.getStatusCode());
        assertTrue(resposta.getBody().chave().matches("arquivos/[0-9a-f-]{36}"));
        assertEquals("text/plain", resposta.getBody().contentType());
        assertEquals(8, resposta.getBody().tamanho());
        verify(armazenamento).enviar(any(), any(byte[].class), any());
        assertFalse(resposta.getBody().chave().contains("nome-do-cliente"));
    }

    @Test
    void rejeitaArquivoVazioComEnvelope400() throws Exception {
        MockMultipartFile multipart = new MockMultipartFile(
                "arquivo", "vazio.txt", "text/plain", new byte[0]);

        mockMvc.perform(multipart("/arquivos").file(multipart))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Envie um arquivo no campo 'arquivo'."));
        verify(armazenamento, never()).enviar(any(), any(byte[].class), any());
    }

    @Test
    void rejeitaArquivoMaiorQueLimite() {
        properties.setMaxBytes(2);
        MockMultipartFile multipart = new MockMultipartFile("arquivo", "a.txt", "text/plain", new byte[] {1, 2, 3});

        ResponseStatusException erro = assertThrows(ResponseStatusException.class, () -> controller.enviar(multipart));

        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, erro.getStatusCode());
        verify(armazenamento, never()).enviar(any(), any(byte[].class), any());
    }

    @Test
    void rejeitaUploadSemBucketConfigurado() {
        when(armazenamento.estaConfigurado()).thenReturn(false);

        ResponseStatusException erro = assertThrows(ResponseStatusException.class,
                () -> controller.enviar(new MockMultipartFile("arquivo", new byte[] {1})));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, erro.getStatusCode());
    }

    @Test
    void downloadDevolveBytesMimeEAttachment() {
        UUID id = UUID.randomUUID();
        byte[] conteudo = "dados".getBytes();
        when(armazenamento.baixar("arquivos/" + id)).thenReturn(new ArquivoS3(conteudo, "text/plain"));

        var resposta = controller.baixar(id);

        assertArrayEquals(conteudo, resposta.getBody());
        assertEquals(MediaType.TEXT_PLAIN, resposta.getHeaders().getContentType());
        assertTrue(resposta.getHeaders().getFirst("Content-Disposition").startsWith("attachment"));
        assertEquals("nosniff", resposta.getHeaders().getFirst("X-Content-Type-Options"));
    }

    @Test
    void visualizaImagemInline() {
        UUID id = UUID.randomUUID();
        when(armazenamento.baixar("arquivos/" + id)).thenReturn(new ArquivoS3(new byte[] {1}, "image/png"));

        var resposta = controller.visualizar(id);

        assertTrue(resposta.getHeaders().getFirst("Content-Disposition").startsWith("inline"));
        assertEquals("sandbox; default-src 'none'", resposta.getHeaders().getFirst("Content-Security-Policy"));
    }

    @Test
    void visualizacaoDeHtmlPermaneceComoAttachment() {
        UUID id = UUID.randomUUID();
        when(armazenamento.baixar("arquivos/" + id)).thenReturn(new ArquivoS3(new byte[] {1}, "text/html"));

        var resposta = controller.visualizar(id);

        assertTrue(resposta.getHeaders().getFirst("Content-Disposition").startsWith("attachment"));
    }

    @Test
    void usaMimeSeguroSeMetadadoForInvalido() {
        UUID id = UUID.randomUUID();
        when(armazenamento.baixar("arquivos/" + id)).thenReturn(new ArquivoS3(new byte[] {1}, "tipo inválido"));

        var resposta = controller.baixar(id);

        assertEquals(MediaType.APPLICATION_OCTET_STREAM, resposta.getHeaders().getContentType());
    }

    @Test
    void exclusaoUsaChaveConfinadaAoPrefixoDeArquivos() {
        UUID id = UUID.randomUUID();

        controller.remover(id);

        verify(armazenamento).removerArquivo("arquivos/" + id);
    }

    @Test
    void arquivoAusenteRetornaEnvelopePadronizado404() throws Exception {
        UUID id = UUID.randomUUID();
        when(armazenamento.baixar("arquivos/" + id))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Arquivo nao encontrado."));

        mockMvc.perform(get("/arquivos/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").value("Arquivo nao encontrado."));
    }

    @Test
    void erroDePermissaoNaExclusaoRetornaEnvelopePadronizado403() throws Exception {
        UUID id = UUID.randomUUID();
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Permissao negada pelo S3."))
                .when(armazenamento).removerArquivo("arquivos/" + id);

        mockMvc.perform(delete("/arquivos/{id}", id))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"))
                .andExpect(jsonPath("$.message").value("Permissao negada pelo S3."));
    }
}
