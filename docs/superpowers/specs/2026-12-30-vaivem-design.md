# Vaivém: mandar coisas entre o Motorola e o Mac mini

Desenho aprovado em 2026-12-30. Nome: **Vaivém**, porque as coisas vão e voltam.

## Para que serve
Mandar rápido arquivos, fotos, texto e links, do celular para o Mac e do Mac para o celular, de qualquer rede.

## Objetivos
- No celular: "Compartilhar → Vaivém" em qualquer app, sem mais passos.
- No Mac: app na barra de menus; arrastar um arquivo ou colar um texto envia para o celular.
- Os dois lados avisam com notificação quando chega algo.
- Histórico do que foi trocado nos dois.

## Fora do escopo
- Vários usuários ou vários celulares.
- Navegar nos arquivos do Mac pelo celular, ou o contrário.
- Sincronizar pastas ou a área de transferência automaticamente.
- iPhone, Windows, loja de apps.

Falharia se: alguém que não seja você conseguir enviar ou ler algo, um envio grande se perder ao cair a rede, ou mandar uma foto der mais trabalho que mandar para si mesmo num mensageiro.

## Caminhos considerados
1. **Tailscale (recomendado por mim).** Nada exposto na internet; o celular precisa do Tailscale ligado.
2. **Só no mesmo Wi-Fi.** Mais simples; não funciona fora de casa.
3. **Endereço público (escolhido por você).** Funciona de qualquer lugar sem outro app; em troca, há na internet um serviço que grava arquivos no seu Mac.

## Como funciona
**App do Mac** (Swift, barra de menus, abre no login). Traz dentro dele o servidor (em Go). A porta pública escuta só na rede interna do Docker (`192.168.64.1:8788`), onde o Caddy a alcança; o controle pelo próprio Mac fica em `127.0.0.1:8789`.

**Acesso de fora:** `https://vaivem.example.com:8443`, pelo Caddy que já atende o metroweb. A porta já está aberta no roteador e o conteúdo não passa por terceiros. Precisa do registro DNS e de uma entrada no Caddy.

**App do Motorola** (Android nativo, instalado por APK). Recebe o "Compartilhar", tem o histórico e um serviço em segundo plano que espera itens do Mac (com o aviso fixo do Android).

## Segurança
- Sem senha digitada: o Mac mostra um código de pareamento, válido por 5 minutos e uma única vez; o celular troca o código por uma chave longa aleatória.
- Só o celular pareado é aceito. No Mac há um botão "desconectar celular".
- Tentativas erradas de pareamento são limitadas; fora da janela de pareamento, pareamento é recusado.
- O que chega só é gravado em `~/Downloads/Vaivém`. O nome do arquivo é limpo, nada é sobrescrito e nada é aberto ou executado sozinho.
- O servidor não lista nem lê arquivos do Mac: só entrega o que você colocou na fila de envio.

## Comportamento
- Arquivos em partes, com retomada se a rede cair. Sem limite de tamanho; só o espaço em disco.
- Mac desligado: o celular guarda o envio e tenta de novo.
- Celular offline: o item fica na fila do Mac até ser baixado.
- No celular, arquivos vão para `Downloads/Vaivém`.
- Texto recebido: tocar na notificação copia. Link: tocar abre.
- Pouco espaço em disco: recusa o envio com mensagem clara.

## Fica a cargo de quem construir
Aparência, formato das mensagens, tamanho das partes, como o app do Mac é empacotado. O Mac tem só as ferramentas de linha de comando do Swift (sem Xcode).

## Mudanças no seu ambiente (cada uma pedirá seu ok)
Registro DNS, entrada no Caddy e reinício dele (interrompe o acesso por alguns segundos), app no login do Mac, APK no celular.
