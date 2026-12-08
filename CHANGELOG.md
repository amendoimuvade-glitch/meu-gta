# Changelog — Zach Performance

Histórico de mudanças do app, em pt-BR. Versões de teste (debug); não há
datas aqui porque as datas das builds não foram registradas — só se sabe
que a build #15 do GitHub Actions passou.

Formato inspirado no [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/):
`Adicionado`, `Corrigido`, `Alterado`.

## [Não lançado] — mudanças até a build #15

Build #15 do workflow "Build debug APK" passou. O que mudou desde a
versão inicial, agrupado por área (os números das builds intermediárias
não foram registrados, por isso as mudanças não são atribuídas a uma build
específica):

### Adicionado

- **Seção "Deixar liso" (um toque):** aplica animações do sistema em 0.5x,
  limpa o cache de todos os apps (`pm trim-caches 1G`) e fecha apps em 2º
  plano, com diálogo de confirmação antes e o resultado real de cada passo
  mostrado na tela. Botões separados: "Animações 0.5x", "Animações normais
  (1x)", "Limpar cache" e "Trocar renderizador". Tudo reversível.
- **API gráfica por jogo:** cada jogo pode usar Padrão do sistema, Nativa —
  OpenGL ou Vulkan — ANGLE (mesmo mecanismo de "Preferências do driver
  gráfico" das Opções do desenvolvedor; a escolha vale quando o jogo for
  aberto de novo). Também há o botão global "Trocar renderizador"
  (Vulkan via `skiavk`).
- **Debloat seguro com restauração:** lista de apps pré-instalados
  removíveis a partir de um catálogo interno, com lista de "nunca tocar"
  (sistema, launcher, interface do sistema) que barra qualquer pacote
  desses; remoção só para o usuário (`pm uninstall -k --user 0`), com
  confirmação mostrando cada pacote, e botão "Restaurar removidos"
  (`pm install-existing`).
- **Redesign roxo estilo VOID:** fundo escuro, roxo como cor principal
  (`#7C4DFF`, variante `#5E35B1`), cards arredondados com ícone e
  "Saiba mais", interruptores roxos, grade de jogos com capa e botão roxo
  grande na parte de baixo. Inspiração no app VOID ADB, não cópia.

### Corrigido

- **Crash da bolinha do Game Turbo:** a bolinha fechava (crash) ao ser
  ligada no Android 14. Agora ela roda como foreground service com o tipo
  `specialUse` exigido pelo Android 14, com notificação "Bolinha do Game
  Turbo ligada"; se o serviço não conseguir iniciar, ele se encerra
  sozinho em vez de travar o app.
- **Lista de jogos vazia:** a lista de jogos instalados aparecia vazia. A
  detecção agora combina os apps do launcher, os apps instalados e uma
  lista de pacotes de jogos conhecidos, e usa o acesso ao uso de apps para
  mostrar o último uso de cada jogo.
- **Pesquisa do agente sem resultado:** a pesquisa do agente voltava vazia
  porque o DuckDuckGo HTML mudou o formato e bloqueia o acesso direto.
  Agora a pesquisa tenta, nesta ordem: DuckDuckGo Lite (HTML simples e
  estável), DuckDuckGo HTML e Bing. Sem resultado ou sem internet, o app
  avisa honestamente em vez de fingir que pesquisou.

### Alterado

- **README reescrito:** agora documenta o que o app faz e o que NÃO faz
  (sem root, sem overclock, FPS da tela e não do jogo, benchmark
  comparativo e não AnTuTu), como instalar o APK, como ativar o Shizuku
  sem PC e a lista de permissões com o motivo de cada uma.
- **Versão da biblioteca do Shizuku corrigida na documentação:** o README
  antigo dizia 13.1.5, mas o código usa 12.1.0 (`dev.rikka.shizuku:api` e
  `:provider`, versão mais recente da biblioteca cliente; o app Shizuku
  servidor é v13.6.0).

## v0.1.0-bruto — versão inicial de teste

Primeira versão bruta, feita para testar no aparelho de verdade
(`versionName 0.1.0-bruto`, `versionCode 1`).

### Adicionado

- **Detecção do aparelho** em tempo de execução (fabricante, modelo,
  Android, SoC, GPU, RAM, armazenamento, tela, bateria), sem nenhum modelo
  fixo no código; Moto G53 5G só como exemplo marcado, se a detecção falhar.
- **Painel** com bateria (% e saúde), uso de CPU, GPU, temperatura, RAM e
  armazenamento, com botão "Atualizar dados".
- **Agente de melhoria:** lê o estado atual do celular, monta consultas a
  partir do aparelho detectado e pesquisa na internet (DuckDuckGo HTML, sem
  chave de API); resultados com título, resumo e fonte; "Aplicar" só para
  ações seguras, com confirmação; sugestões OFFLINE marcadas como tal;
  ações de root marcadas como "Precisa de root — não dá".
- **Benchmark comparativo:** ~4 s de carga real de CPU (crivo de primos até
  50.000), com "Antes" e "Depois" e melhora em %.
- **Central de permissões:** cada permissão com motivo em pt-BR, estado
  (CONCEDIDA/NEGADA) e botão "Conceder" — Shizuku, overlay, modificar
  configurações do sistema, Não Perturbe, notificações, uso de apps e
  ignorar otimização de bateria.
- **Game Turbo:** modos Equilibrado, Bateria e Turbo; bloqueio de
  notificações e chamadas, Não Perturbe e brilho por modo; gravação de tela
  (MediaProjection); bolinha flutuante arrastável com FPS + temperatura e
  painel rápido; configuração por jogo (modo, DND, notificações).
- **Shizuku:** biblioteca oficial, `ShizukuProvider` declarado no
  AndroidManifest e guia de ativação sem PC (depuração sem fio).

### Limitações conhecidas da v0.1.0-bruto

- Sem o Shizuku rodando, as ações com privilégio falham e o erro real é
  mostrado.
- GPU, temperatura e capacidade da bateria podem aparecer como
  "não disponível".
- Overclock e mudanças de CPU/GPU/thermal: impossíveis sem root.
- Benchmark comparativo dentro do mesmo aparelho — não é AnTuTu.
- Não testado em aparelho real ainda.
