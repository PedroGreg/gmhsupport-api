package br.com.gmhsupport.controller;

import br.com.gmhsupport.dto.response.PagamentoResponseDTO;
import br.com.gmhsupport.integracao.MercadoPagoClient;
import br.com.gmhsupport.integracao.MercadoPagoException;
import br.com.gmhsupport.services.PagamentoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static br.com.gmhsupport.integracao.MercadoPagoClient.texto;

// Rotas de TESTE do Mercado Pago, só para o administrador (token ROLE_ADMIN).
// Chamam o Mercado Pago direto, sem abrir chamado, e devolvem a resposta para diagnóstico.
//  GET  /admin/teste/mp                      -> como a API está configurada (sem mostrar o token)
//  POST /admin/teste/pix                     -> tenta criar um Pix e mostra o resultado/erro do Mercado Pago
//  POST /admin/teste/cartao                  -> cria uma página do Checkout Pro e devolve o link
//  GET  /admin/teste/pagamento-mp/{id}       -> consulta um pagamento no Mercado Pago pelo id
//  POST /admin/teste/pagamentos/{id}/aprovar -> aprova um pagamento daqui sem o Mercado Pago (só PAGAMENTO_SIMULADO=true)
@Tag(name = "Testes do Mercado Pago (admin)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/admin/teste")
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
public class TesteMercadoPagoController {

    private final MercadoPagoClient mp;
    private final PagamentoService pagamentoService;

    @Value("${gmh.mp.email-pagador-teste:}")
    private String emailPagadorTeste;
    @Value("${gmh.api.url-publica:https://gmhsupport-api.onrender.com}")
    private String urlPublica;

    public TesteMercadoPagoController(MercadoPagoClient mp, PagamentoService pagamentoService) {
        this.mp = mp;
        this.pagamentoService = pagamentoService;
    }

    @Operation(description = "Configuração atual do Mercado Pago na API (o token nunca é mostrado)")
    @GetMapping("/mp")
    public ResponseEntity<Map<String, Object>> configuracao() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("mercadoPagoConfigurado", mp.configurado());
        r.put("pagamentoSimulado", pagamentoService.modoSimulado());
        r.put("emailPagadorTeste", emailPagadorTeste == null || emailPagadorTeste.isBlank() ? null : emailPagadorTeste);
        r.put("urlPublica", urlPublica);
        r.put("webhook", urlPublica.replaceAll("/+$", "") + "/pagamento/webhook");
        return ResponseEntity.ok(r);
    }

    @Operation(description = "Tenta criar um Pix no Mercado Pago. valor padrão 5.01; email padrão = MP_EMAIL_PAGADOR_TESTE")
    @PostMapping("/pix")
    public ResponseEntity<Map<String, Object>> pix(@RequestParam(defaultValue = "5.01") BigDecimal valor,
                                                   @RequestParam(required = false) String email) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("transaction_amount", valor.setScale(2, RoundingMode.HALF_UP));
        corpo.put("description", "GMH Support - teste de Pix");
        corpo.put("payment_method_id", "pix");
        corpo.put("external_reference", "gmh-teste-" + System.currentTimeMillis());
        corpo.put("payer", Map.of("email", pagador(email)));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("pagadorUsado", pagador(email));
        try {
            Map<String, Object> resp = mp.criarPagamento(corpo, "gmh-teste-pix-" + UUID.randomUUID());
            r.put("ok", true);
            r.put("idMercadoPago", texto(resp, "id"));
            r.put("status", texto(resp, "status"));
            r.put("statusDetalhe", texto(resp, "status_detail"));
            r.put("copiaECola", texto(resp, "point_of_interaction", "transaction_data", "qr_code"));
            r.put("linkPix", texto(resp, "point_of_interaction", "transaction_data", "ticket_url"));
        } catch (MercadoPagoException e) {
            r.put("ok", false);
            r.put("erro", e.getMessage());
        }
        return ResponseEntity.ok(r);
    }

    @Operation(description = "Cria uma página do Checkout Pro (cartão) e devolve o link para abrir no navegador")
    @PostMapping("/cartao")
    public ResponseEntity<Map<String, Object>> cartao(@RequestParam(defaultValue = "5.01") BigDecimal valor,
                                                      @RequestParam(required = false) String email) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", "GMH Support - teste de cartão");
        item.put("quantity", 1);
        item.put("currency_id", "BRL");
        item.put("unit_price", valor.setScale(2, RoundingMode.HALF_UP));

        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("items", List.of(item));
        corpo.put("payer", Map.of("email", pagador(email)));
        corpo.put("external_reference", "gmh-teste-" + System.currentTimeMillis());

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("pagadorUsado", pagador(email));
        try {
            Map<String, Object> resp = mp.criarPreferencia(corpo);
            r.put("ok", true);
            r.put("link", texto(resp, "init_point"));
        } catch (MercadoPagoException e) {
            r.put("ok", false);
            r.put("erro", e.getMessage());
        }
        return ResponseEntity.ok(r);
    }

    @Operation(description = "Consulta um pagamento no Mercado Pago pelo id (status, valor, referência)")
    @GetMapping("/pagamento-mp/{id}")
    public ResponseEntity<Map<String, Object>> consultar(@PathVariable String id) {
        Map<String, Object> r = new LinkedHashMap<>();
        try {
            Map<String, Object> resp = mp.buscarPagamento(id);
            r.put("ok", true);
            r.put("status", texto(resp, "status"));
            r.put("statusDetalhe", texto(resp, "status_detail"));
            r.put("valor", resp.get("transaction_amount"));
            r.put("tipo", texto(resp, "payment_type_id"));
            r.put("metodo", texto(resp, "payment_method_id"));
            r.put("referencia", texto(resp, "external_reference"));
        } catch (MercadoPagoException e) {
            r.put("ok", false);
            r.put("erro", e.getMessage());
        }
        return ResponseEntity.ok(r);
    }

    @Operation(description = "Aprova um pagamento do app sem o Mercado Pago (id do pagamento daqui). Só com PAGAMENTO_SIMULADO=true")
    @PostMapping("/pagamentos/{id}/aprovar")
    public ResponseEntity<PagamentoResponseDTO> aprovar(@PathVariable Long id) {
        return ResponseEntity.ok(pagamentoService.aprovarSimulado(id));
    }

    private String pagador(String email) {
        if (email != null && !email.isBlank()) return email.trim();
        if (emailPagadorTeste != null && !emailPagadorTeste.isBlank()) return emailPagadorTeste.trim();
        return "cliente.teste@gmail.com";
    }
}
