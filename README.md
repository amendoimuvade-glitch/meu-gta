# Zach Performance

App de desempenho para Android, em Kotlin. Ele detecta o aparelho em tempo
de execução (fabricante, modelo, Android, SoC, GPU, RAM, armazenamento, tela,
bateria) e reúne, num só lugar, as melhorias que dá para fazer **sem root**:
pesquisa de melhorias na internet, "Deixar liso" com um toque, API gráfica
por jogo, debloat seguro com restauração e Game Turbo com bolinha flutuante.

> Versão de teste, feita para usar no aparelho de verdade. Se alguma coisa
> não funcionar, a gente corrige e testa de novo. Nada aqui finge resultado:
> o que o app não consegue ler ou fazer aparece como "não disponível" ou
> com o erro real, nunca como se tivesse funcionado.

- Pacote: `com.motobomba.performance`
- Kotlin, minSdk 26 (Android 8.0), targetSdk 34, compileSdk 34
- Versão atual: `0.1.0-bruto` (versionCode 1)
- Build #15 do GitHub Actions passou; o APK sai como artefato
  `motobomba-performance-debug`
- Aparelho usado como referência nos testes: Moto G53 5G (Snapdragon 480+,
  Android 13/14, 4 GB de RAM). **Nenhum modelo é fixo no código**: o app
  detecta qualquer Android e, se a detecção falhar, o Moto G53 aparece só
  como exemplo, marcado como exemplo.

## O que o app faz

### 1. Painel do aparelho

"Aparelho detectado: \<fabricante> \<modelo>" + detalhes (Android, SoC, GPU,
RAM total, armazenamento total, tela, bateria em mAh quando o sistema
informa), bateria (% e saúde), uso de CPU, GPU, temperatura, RAM usada/livre
e armazenamento livre. Botão "Atualizar dados" para ler tudo de novo.

### 2. Agente de melhoria (pesquisa REAL na internet)

O botão "PESQUISAR MELHORIAS PARA O MEU CELULAR" primeiro lê o estado
**atual** do celular e depois pesquisa de verdade na internet, sem chave
de API, com consultas montadas a partir do aparelho **detectado** (ex.:
"\<modelo> melhorar desempenho", "\<SoC> esquentando como resolver") e do
problema atual (quente, pouca RAM, bateria baixa, pouco espaço).

A pesquisa tenta, nesta ordem: **DuckDuckGo Lite** (HTML simples e estável),
DuckDuckGo HTML e **Bing**. O DuckDuckGo HTML mudou o formato e muitas vezes
bloqueia o acesso direto — por isso o Lite é a primeira tentativa.

Cada resultado aparece com título, resumo e **fonte (link)**. "Aplicar" só
existe quando o resultado tem uma ação segura correspondente, e antes de
executar o app mostra um diálogo de confirmação. Se não houver internet,
o app diz isso honestamente e mostra só sugestões básicas marcadas como
OFFLINE — nunca como resultado de pesquisa. Ação que precisa de root aparece
como "Precisa de root — não dá", com o botão desativado.

### 3. Deixar liso (um toque)

A seção "Deixar liso" aplica, com o Shizuku e depois de confirmação:

- **Animações do sistema em 0.5x** (a interface fica mais rápida);
- **Limpar cache** de todos os apps (`pm trim-caches 1G`);
- **Fechar apps em 2º plano**.

Depois de aplicar, o app mostra o resultado real de cada passo na tela.
Também há botões separados: "Animações 0.5x", "Animações normais (1x)",
"Limpar cache" e "Trocar renderizador". Tudo é reversível: as animações
voltam com o botão "Animações normais". O "Deixar liso" precisa do Shizuku
com permissão — sem ele, o app avisa e não finge que aplicou.

### 4. API gráfica por jogo (OpenGL / Vulkan via ANGLE)

Na lista de jogos, cada jogo pode ter sua API gráfica: **Padrão do
sistema**, **Nativa — OpenGL** ou **Vulkan — ANGLE**. É o mesmo mecanismo
de "Opções do desenvolvedor > Preferências do driver gráfico": o app grava
a escolha por jogo (`angle_gl_driver_selection_pkgs/values`) e ela vale
quando o jogo for aberto de novo. Vulkan (ANGLE) costuma ir melhor no
Adreno, mas o certo é testar os dois — o app não promete ganho, e dá para
voltar para o padrão a qualquer momento. Precisa do Shizuku com permissão.

### 5. Debloat seguro (sem root, com restauração)

O app lista apps pré-instalados que dá para remover com segurança, a
partir de um catálogo interno, e **nunca** toca em apps do sistema, launcher
ou interface do sistema (há uma lista de "nunca tocar" que barra qualquer
pacote desses, mesmo que entre no catálogo por engano).

A remoção é só para o seu usuário (`pm uninstall -k --user 0`): o app não
some do sistema de verdade e **dá para restaurar** com o botão "Restaurar
removidos" (`pm install-existing`). O app guarda a lista do que removeu e
pede confirmação mostrando cada pacote antes de remover. Precisa do Shizuku
com permissão.

### 6. Game Turbo

Três modos — **Equilibrado**, **Bateria** e **Turbo** — com o modo ativo
sempre visível. Turbo fecha apps em 2º plano (Shizuku), liga o Não Perturbe
e deixa o brilho alto; Bateria fecha o 2º plano e baixa o brilho;
Equilibrado é o meio-termo. Enquanto joga: bloquear notificações
(NotificationListener), Não Perturbe e bloquear chamadas (filtro total do
Não Perturbe) — cada um pede a permissão antes e avisa se foi negado.

Seções: (1) Otimizar o celular/jogo, (2) Fechar apps em 2º plano,
(3) Gravar tela (MediaProjection, vídeo salvo na pasta de filmes do app).

**Bolinha flutuante do Game Turbo:** quando ligada, aparece um círculo com
"Z" por cima de qualquer jogo. A bolinha pode ser **arrastada** para
qualquer canto da tela; um toque nela abre o painel do Game Turbo com FPS +
temperatura, botões de modo (Equilibrado / Bateria / Turbo), fechar apps em
2º plano e liga/desliga do Não Perturbe. Sem a permissão "Mostrar por cima
de outros apps" a bolinha **não** aparece — o app abre a tela da permissão
e explica isso, sem fingir que ligou.

A bolinha roda como **foreground service** (serviço em primeiro plano, com
notificação "Bolinha do Game Turbo ligada"). No Android 14 ela usa o tipo
`specialUse`, como o sistema exige — foi isso que corrigiu o crash que
fechava a bolinha ao ligar. Se o serviço não conseguir iniciar, ele se
encerra sozinho em vez de travar o app.

**FPS medido com Choreographer: são os quadros da tela do aparelho, não o
FPS interno do jogo.** Temperatura vem do sensor do aparelho. O que não der
para ler aparece como "não disponível".

**Por jogo:** lista os jogos instalados, mostra a análise (último uso,
aparelho detectado) e salva modo, Não Perturbe e notificações por jogo.

### 7. Testar desempenho (benchmark comparativo)

Roda ~4 s de carga real de CPU (crivo de primos até 50.000 em loop +
contagem) e mostra uma pontuação. O primeiro teste vira o "Antes"; os
seguintes viram o "Depois" e o app mostra a melhora em % (salvo no celular,
em SharedPreferences). **É um teste simples, dentro do mesmo aparelho —
não é AnTuTu e não pode ser comparado com a pontuação de outro celular.**

### 8. Central de permissões

Lista cada permissão que o app realmente precisa, com o motivo em pt-BR e o
estado (CONCEDIDA/NEGADA), e um botão "Conceder" por permissão. Permissão
negada = recurso indisponível, sem fingir que funcionou. Veja a lista
completa em [Permissões](#permissões).

## O que o app NÃO faz

- **Não faz root** e não pede root. Nada aqui desbloqueia o aparelho.
- **Não faz overclock** nem muda relógio de CPU/GPU, governador de CPU ou
  limite térmico — isso precisa de root/kernel personalizado e está fora
  desta versão. O app diz isso quando o assunto aparece.
- **Não mede o FPS interno do jogo.** O FPS da bolinha é o da tela do
  aparelho (Choreographer).
- **Não é AnTuTu.** O benchmark é comparativo, só dentro do mesmo aparelho.
- **Não promete deixar nenhum jogo liso.** Em aparelho fraco, o ganho é
  limitado: fechar 2º plano, limpar cache e animações 0.5x ajudam a
  interface e liberam RAM, mas não criam hardware que não existe.
- **Não coleta seus dados.** O app não tem conta, não envia nada para
  servidor próprio e não mostra propaganda. A única coisa que sai do
  celular é a pesquisa do agente (as consultas, com modelo e SoC do
  aparelho, vão para o DuckDuckGo/Bing) e os downloads do Shizuku, se você
  instalar pelo link oficial.
- **Não remove apps do sistema de verdade.** O debloat remove só para o
  seu usuário e dá para restaurar.
- **Não funciona sem o Shizuku** para as ações com privilégio (Deixar liso,
  fechar 2º plano via shell, debloat, API gráfica). Sem ele, o painel e o
  benchmark funcionam, e o resto avisa que precisa do Shizuku.

## Leituras: o que é real e o que pode ficar "não disponível"

| Dado | Fonte | Status |
|---|---|---|
| Aparelho detectado | android.os.Build (MANUFACTURER, MODEL, etc.) | Real; se falhar, mostra "não detectado" + Moto G53 só como exemplo marcado |
| Bateria % e saúde | BatteryManager + ACTION_BATTERY_CHANGED | Real |
| Capacidade da bateria (mAh) | PowerProfile interno (reflexão) ou BATTERY_PROPERTY_CHARGE_COUNTER | Real quando o sistema informa; senão "não disponível" |
| Modelo da CPU / SoC | /proc/cpuinfo ("Hardware") | Real |
| Uso de CPU % | diferença de /proc/stat em 300 ms | Real (medido) |
| GPU | /sys/class/kgsl/kgsl-3d0/gpu_model ou name | Pode ficar "não disponível" — app comum geralmente não lê esse arquivo; o app NÃO inventa modelo nenhum |
| Temperatura | /sys/class/thermal/thermal_zone*/temp | Real quando a zona é legível; senão "não disponível" |
| RAM | ActivityManager.MemoryInfo | Real |
| Armazenamento | StatFs do diretório de dados | Real |
| Tela | DisplayMetrics (px + dpi) | Real |
| Benchmark | crivo de primos, tempo real | Real, mas é um teste simples, não é AnTuTu |

## Como instalar o APK

O APK é gerado pelo GitHub Actions. Não há APK dentro deste repositório —
ele sai como artefato de cada build.

1. No celular, abra https://github.com/amendoimuvade-glitch/meu-gta
2. Abra a aba **Actions** do repositório.
3. Toque no workflow **"Build debug APK"** (a build mais recente que
   passou) > baixe o artefato **`motobomba-performance-debug`** > dentro
   dele está o `app-debug.apk`.
4. Abra o APK e toque em **Instalar**. O Android vai pedir para permitir
   "instalar apps desconhecidos" para o navegador ou gerenciador de
   arquivos — permita só desta vez, para esse app.
5. Se o Android avisar que o app é de origem desconhecida, é normal: o APK
   é de depuração (debug), não passou pela Play Store e não é assinado
   como app de loja.

> Para atualizar: repita os passos 2–4 com a build mais recente. Instalar
> por cima da versão anterior mantém os dados (modo por jogo, resultados
> do benchmark, lista de debloat).

## Como ativar o Shizuku (sem PC)

O Shizuku dá ao app o privilégio de ADB para ler dados e aplicar as
melhorias — sem root e sem PC, usando a depuração sem fio do próprio
Android.

1. Instale o Shizuku: https://shizuku.rikka.app/download/ (ou na Play Store).
2. Ative as **Opções do desenvolvedor** (Configurações > Sobre o telefone >
   toque 7 vezes em "Número da versão") e ligue a **Depuração sem fio**.
3. No Shizuku, toque em **Iniciar > Depuração sem fio** e pareie com o
   código que aparecer na tela.
4. Abra o Zach Performance e toque em **"Pedir permissão do Shizuku"**.

Observações honestas:

- A depuração sem fio **desliga quando o celular reinicia** — depois de
  reiniciar, é preciso iniciar o Shizuku de novo (passo 3).
- O Shizuku precisa estar **rodando** para o app usar as ações com
  privilégio. Se ele não estiver instalado ou rodando, o app mostra como
  ligar e continua mostrando os dados básicos sem ele.
- O app usa a biblioteca oficial do Shizuku (`dev.rikka.shizuku:api` e
  `:provider`, versão 12.1.0 — versão mais recente da biblioteca cliente;
  o app Shizuku servidor é v13.6.0) e declara o `ShizukuProvider` no
  AndroidManifest, como manda o guia oficial.
- `Shizuku.newProcess` está depreciado pela Rikka (ela recomenda
  UserService); nesta versão ele ainda é usado porque é o caminho mais
  simples para rodar comandos shell. Uma versão futura deve migrar para
  UserService.

## Permissões

### Permissões normais (concedidas na instalação)

| Permissão | Para que serve |
|---|---|
| `INTERNET` | Pesquisa do agente (DuckDuckGo/Bing) |
| `ACCESS_NETWORK_STATE` | Saber se há internet antes de pesquisar |
| `BATTERY_STATS` | Ler dados da bateria |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | Manter a bolinha do Game Turbo rodando em primeiro plano (Android 14 exige o tipo `specialUse`) |
| `RECEIVE_BOOT_COMPLETED` | Reagir à reinicialização do aparelho |
| `POST_NOTIFICATIONS` | Mostrar a notificação da bolinha ligada (Android 13+) |

### Central de permissões (pedidas dentro do app, com explicação em pt-BR)

| Permissão | Para que serve | Sem ela |
|---|---|---|
| Permissão do **Shizuku** | Ler dados do celular e aplicar melhorias com privilégio de ADB, sem root | Deixar liso, debloat, API gráfica e fechar apps via shell não funcionam |
| **Mostrar por cima de outros apps** | Mostrar a bolinha e a sobreposição de FPS + temperatura enquanto você joga | A bolinha não aparece |
| **Modificar configurações do sistema** (`WRITE_SETTINGS`) | Ajustar o brilho da tela nos modos do Game Turbo | O brilho não muda com o modo |
| **Acesso ao Não Perturbe** | Ligar o Não Perturbe e bloquear chamadas enquanto joga | Sem Não Perturbe automático |
| **Acesso às notificações** | Bloquear notificações enquanto joga (o app descarta as que chegam) | Notificações continuam chegando no jogo |
| **Acesso ao uso de apps** | Listar seus jogos instalados e ver quanto tempo você jogou cada um | Lista de jogos fica vazia ou incompleta |
| **Ignorar otimização de bateria** (só para este app) | Deixar o Zach Performance rodando em 2º plano sem o sistema matar ele | O sistema pode matar o app e a bolinha some |

O app **não** pede root e **não** pede acesso a contatos, localização,
câmera, microfone, SMS ou arquivos pessoais.

## Como o app é (visual)

Fundo escuro, **roxo como cor principal** (`#7C4DFF`, variante `#5E35B1`),
cards arredondados com ícone e "Saiba mais", interruptores roxos, grade de
jogos com capa e um botão roxo grande na parte de baixo. A inspiração veio
do app VOID ADB (vídeo de referência do projeto) — inspiração, não cópia.

## Build local (neste VM / Linux)

```bash
# JDK 17 + Android SDK (API 34, build-tools 34.0.0)
export ANDROID_HOME=$HOME/Android/Sdk
export PATH=$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH
cd android
chmod +x gradlew
# baixe o gradle-wrapper.jar se ele não estiver em gradle/wrapper/:
# https://github.com/gradle/gradle/raw/v8.7.0/gradle/wrapper/gradle-wrapper.jar
./gradlew assembleDebug
# APK em: app/build/outputs/apk/debug/app-debug.apk
```

## Build pelo GitHub Actions (recomendado no celular)

O repositório do usuário é `amendoimuvade-glitch/meu-gta`.

1. No celular, abra https://github.com/amendoimuvade-glitch/meu-gta
2. Suba o conteúdo da pasta `android/` deste projeto para a raiz do
   repositório (branch `main`) — pelo site do GitHub: Add file > Upload files,
   ou pelo app do GitHub. Inclua a pasta `.github/workflows/`.
   (Atenção: o workflow só funciona se `build-apk.yml` estiver em
   `.github/workflows/` na raiz do repositório, não dentro de uma subpasta.)
3. Assim que o push terminar, abra a aba **Actions** do repositório.
4. Toque no workflow "Build debug APK" > baixe o artefato
   `motobomba-performance-debug` > dentro dele está o `app-debug.apk`.
5. No celular, abra o APK e toque em Instalar (permita "instalar apps
   desconhecidos" para o navegador/gerenciador de arquivos, só desta vez).

## Limitações conhecidas

- Sem o Shizuku rodando, as ações do Agente tentam o shell normal do app
  e quase sempre falham por falta de permissão — o erro real é mostrado.
- `pm trim-caches` e `am force-stop` precisam do Shizuku com permissão.
- Overclock / governador de CPU / thermal: impossível sem root — o app diz isso.
- GPU, temperatura e capacidade da bateria podem aparecer como
  "não disponível" dependendo das permissões do sistema no aparelho.
- A pesquisa do Agente depende do DuckDuckGo Lite/HTML e do Bing
  responderem ao acesso direto do celular; se a rede bloquear esse acesso,
  o app avisa e não finge que pesquisou.
- Benchmark é comparativo dentro do mesmo aparelho, não é AnTuTu e não
  pode ser comparado com pontuação de outro celular.
- A API gráfica por jogo (ANGLE/Vulkan) depende do aparelho suportar o
  driver; em alguns jogos pode não mudar nada ou piorar — volte para o
  padrão se estranhar.
- O debloat só remove apps do catálogo interno; se um app que você quer
  tirar não estiver no catálogo, ele não aparece na lista.
- Não testado em aparelho real ainda — este APK é a primeira versão bruta.

## Histórico de mudanças

Veja [CHANGELOG.md](CHANGELOG.md).
