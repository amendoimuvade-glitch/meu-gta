# Zach Performance — v0.1.0 (versão bruta de teste)

App de desempenho para Android — detecta o aparelho em tempo de execução
(fabricante, modelo, Android, SoC, GPU, RAM, armazenamento, tela, bateria).
Testado como alvo no Moto G53 5G (Snapdragon 480+, Android 13/14, 4 GB RAM),
mas NENHUM modelo é fixo no código: se a detecção falhar, o Moto G53 aparece
só como exemplo, marcado como exemplo.
Pacote: `com.motobomba.performance` — Kotlin, minSdk 26, targetSdk 34, compileSdk 34.

> Versão bruta, feita para testar no aparelho de verdade. Se não funcionar,
> a gente itera. Nada aqui finge resultado.

## O que o app faz

1. **Shizuku (primeira tela):** pede a permissão do Shizuku e explica, em
   pt-BR, que ele serve SÓ para ler dados do celular (bateria, CPU, GPU,
   temperatura) e aplicar melhorias aprovadas por você. Se o Shizuku não
   estiver instalado/rodando, mostra como ligar e continua mostrando os
   dados básicos sem ele.
2. **Painel:** "Aparelho detectado: <fabricante> <modelo>" + detalhes
   (Android, SoC, GPU, RAM total, armazenamento total, tela, bateria em mAh
   quando o sistema informa), bateria (% e saúde), modelo e uso de CPU, GPU,
   temperatura, RAM usada/livre e armazenamento livre. Botão "Atualizar dados".
3. **Agente de melhoria (pesquisa REAL):** o botão "PESQUISAR MELHORIAS PARA
   O MEU CELULAR" primeiro lê o estado ATUAL do celular e depois pesquisa de
   verdade na internet (DuckDuckGo HTML, sem chave), com consultas montadas
   a partir do aparelho DETECTADO (ex.: "<modelo> melhorar desempenho",
   "<SoC> esquentando como resolver") + o problema atual (quente, pouca RAM,
   bateria baixa, pouco espaço). Cada resultado aparece com título, resumo e
   FONTE (link). "Aplicar" só existe quando o resultado tem uma ação segura
   correspondente, e antes de executar o app mostra um diálogo de confirmação.
   Se não houver internet, o app diz isso honestamente e mostra só sugestões
   básicas marcadas como OFFLINE — nunca como resultado de pesquisa.
   Ação que precisa de root aparece como "Precisa de root — não dá" e o
   botão fica desativado.
4. **Testar desempenho:** roda ~4 s de carga real de CPU (crivo de primos
   até 50.000 em loop + contagem) e mostra uma pontuação. O primeiro teste
   vira o "Antes"; os seguintes viram o "Depois" e o app mostra a melhora
   em % (salvo no celular, em SharedPreferences).
5. **Central de permissões:** lista cada permissão que o app realmente
   precisa, com o motivo em pt-BR e o estado (CONCEDIDA/NEGADA), e um botão
   "Conceder" por permissão: Shizuku, mostrar por cima de outros apps,
   modificar configurações do sistema (WRITE_SETTINGS, para o brilho nos
   modos do Game Turbo), acesso ao Não Perturbe, acesso às notificações,
   acesso ao uso de apps e ignorar otimização de bateria (só para este app).
   Permissão negada = recurso indisponível, sem fingir que funcionou.
   O app NÃO pede root e NÃO muda relógio de CPU/GPU nem limite térmico —
   isso precisa de root/kernel personalizado e está fora desta versão.
6. **Game Turbo:** três modos — Equilibrado, Bateria e Turbo — com o modo
   ativo sempre visível. Turbo fecha apps em 2º plano (Shizuku), liga o Não
   Perturbe e deixa o brilho alto; Bateria fecha o 2º plano e baixa o brilho;
   Equilibrado é o meio-termo. Enquanto joga: bloquear notificações
   (NotificationListener), Não Perturbe e bloquear chamadas (filtro total do
   Não Perturbe) — cada um pede a permissão antes e avisa se foi negado.
   Seções: (1) Otimizar o celular/jogo, (2) Fechar apps em 2º plano,
   (3) Gravar tela (MediaProjection, vídeo salvo na pasta de filmes do app).
   Bolinha flutuante do Game Turbo (GameOverlayService): quando ligada,
   aparece um círculo verde com "Z" por cima de qualquer jogo. A bolinha
   pode ser ARRASTADA para qualquer canto da tela; um toque nela abre o
   painel do Game Turbo com FPS + temperatura, botões de modo (Equilibrado /
   Bateria / Turbo), fechar apps em 2º plano e liga/desliga do Não Perturbe.
   Sem a permissão "Mostrar por cima de outros apps" a bolinha NÃO aparece
   — o app abre a tela da permissão e explica isso, sem fingir que ligou.
   FPS medido com Choreographer (quadros da tela do aparelho, não o FPS
   interno do jogo) e temperatura do sensor — o que não der para ler aparece
   como "não disponível". Por jogo: lista os jogos instalados, mostra a
   análise (último uso, aparelho detectado) e salva modo/DND/notificações
   por jogo.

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

## Shizuku

- Biblioteca oficial: `dev.rikka.shizuku:api:13.1.5` e
  `dev.rikka.shizuku:provider:13.1.5` (Maven Central — versão mais recente
  da biblioteca cliente; o app Shizuku servidor é v13.6.0).
- `ShizukuProvider` declarado no AndroidManifest, como manda o guia oficial.
- `Shizuku.newProcess` está depreciado pela Rikka (ela recomenda UserService);
  nesta v0.1 ele ainda é usado porque é o caminho mais simples para rodar
  comandos shell. A v0.2 deve migrar para UserService.

## Como ligar o Shizuku (sem PC)

1. Instale o Shizuku: https://shizuku.rikka.app/download/ (ou Play Store).
2. Ative as Opções do desenvolvedor e a Depuração sem fio.
3. No Shizuku, toque em Iniciar > Depuração sem fio e pareie com o código.
4. Abra o Zach Performance e toque em "Pedir permissão do Shizuku".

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

## Limitações conhecidas (v0.1)

- Sem o Shizuku rodando, as ações do Agente tentam o shell normal do app
  e quase sempre falham por falta de permissão — o erro real é mostrado.
- `pm trim-caches` e `am force-stop` precisam do Shizuku com permissão.
- Overclock / governador de CPU / thermal: impossível sem root — o app diz isso.
- GPU, temperatura e capacidade da bateria podem aparecer como
  "não disponível" dependendo das permissões do sistema no aparelho.
- A pesquisa do Agente usa o DuckDuckGo HTML direto do celular; se a rede
  bloquear esse acesso, o app avisa e não finge que pesquisou.
- Benchmark é comparativo dentro do mesmo aparelho, não é AnTuTu e não
  pode ser comparado com pontuação de outro celular.
- Não testado em aparelho real ainda — este APK é a primeira versão bruta.
