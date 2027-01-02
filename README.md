# Estante

App Android do Ricardo e da Leonor para a biblioteca lá de casa. Faz o que o Goodreads faz para nós e o que ele não faz.

## O que faz

- **Biblioteca física.** Cada livro diz se o temos, em que formato (papel, e-book, audiolivro) e onde está. Empréstimos com nome e data, e uma lista dos que andam fora de casa.
- **Código de barras.** Aponta-se a câmara à contracapa e o livro entra com título, autor, páginas e capa (Google Books, com o Open Library de reserva). Também dá para procurar pelo título ou escrever à mão. Em Mais pode guardar-se uma chave própria da API do Google Books, para ter quota só nossa.
- **Dois leitores.** O Ricardo e a Leonor têm cada um o seu estado, nota, datas, página e opinião em cada livro. A ficha mostra o que o outro achou.
- **A ler.** Livros abertos com progresso por página ou por percentagem. No fim, a app pede a data em que se acabou, a classificação e uma pequena opinião.
- **Próxima leitura.** Sugestões a partir do que está por ler, com mais peso para o que espera há anos, para autores a quem se dá boa nota e para o que o outro adorou. Filtros por tamanho e "só em papel cá em casa".
- **Números.** Meta anual, livros por mês, páginas, o mais longo e o mais curto, autores preferidos, distribuição das notas, livros lidos pelos dois e o que está à espera há mais tempo.
- **Citações e notas** em cada livro.
- **Goodreads nos dois sentidos.** Importa o CSV de exportação as vezes que se quiser, sem duplicar e sem desfazer o que foi marcado na app. Exporta no formato que o Goodreads aceita.
- **Leitor de livros digitais.** Junta à estante os livros da pasta Books do Google Drive e das subpastas (EPUB, MOBI, PDF e TXT abrem na app). Procura livros novos sempre que se abre, e o título acompanha o nome do ficheiro, a não ser que tenha sido corrigido à mão. A pasta de topo dentro da Books ("04. Policial e thriller") é a categoria do livro, sem o número, e se o livro mudar de pasta a categoria acompanha, menos as escolhidas à mão. Para ler, descarrega uma cópia para o cartão SD (ou para a memória, se não houver cartão), que depois se pode tirar, sozinha ao marcar como lido ou à mão. Letra ajustável, cores papel, sépia e noite, índice de capítulos e posição guardada.
- **Audiolivros.** Cada pasta com MP3 (ou M4B, M4A, OGG, FLAC…) dentro da Books é um audiolivro. O título vem do nome da pasta ("Autor - Título"), as faixas seguem os números dos ficheiros e a imagem da pasta serve de capa. O leitor tem faixas, saltos, velocidade e posição guardada, e toca com o ecrã desligado.
- **PDF para EPUB.** Um PDF com texto pode ser convertido num EPUB (letra ajustável e leitura em voz alta). A cópia fica guardada no Drive, na pasta "Apps/Estante-app/Estante - convertidos". O PDF original não é tocado.
- **Ler em voz alta**, com a voz do telemóvel, também com o ecrã desligado.
- **Os teus ficheiros no Drive só são lidos.** Um Google Apps Script na conta do Ricardo, limitado pelo manifesto a `drive.readonly` e `drive.file` (este último só deixa escrever nos ficheiros que o próprio script cria), lista a pasta e dá à app um token de leitura. A app só faz pedidos GET e só apaga ficheiros dentro da sua própria pasta no telemóvel.
- **Sincronização** entre os dois telemóveis através de um ficheiro JSON no Google Drive, que serve também de cópia de segurança. Sincroniza ao abrir e ao sair da app e sempre que se actualiza uma leitura. Leva também as metas, os nomes e as categorias criadas.
- **Reinstalar.** Com a cópia de segurança do Android ligada, a app volta com a ligação ao Drive feita. Sem ela, basta pôr em Mais › Livros digitais o URL e a chave do script (em Apps/Estante-app, no Drive), e os livros e as leituras voltam.

## Instalar

1. Abre `Releases` neste repositório no telemóvel e descarrega `estante-vX.apk` (o número é a versão).
2. Abre o ficheiro e autoriza o browser a instalar apps desconhecidas, quando pedir.
3. Em **Mais**, escolhe quem lê neste telemóvel, importa o CSV do Goodreads e cria o ficheiro de sincronização.
4. No telemóvel da Leonor, instala o mesmo APK, escolhe "Leonor" e, em vez de criar, escolhe o ficheiro existente (partilhado contigo no Drive).

Cada vez que há alterações no código, o GitHub compila sozinho uma nova versão. Basta instalar por cima.
