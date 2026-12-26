use strict; use warnings; use utf8;
use Encode qw(decode encode);
use File::Basename;
binmode(STDOUT, ":utf8");

# 사용: perl final_check.pl <02_설계방향 폴더>
my $D2 = decode('UTF-8', $ARGV[0] // 'C:/0_dev/03_업종DB관리/02_설계방향');

sub slurp { my ($f)=@_; open(my $fh, "<:encoding(UTF-8)", encode('UTF-8',$f)) or return undef; local $/; my $t=<$fh>; close $fh; return $t; }

my @files = sort glob(encode('UTF-8', "$D2/*.md") . " " . encode('UTF-8', "$D2/참고자료/*.md"));
@files = map { decode('UTF-8',$_) } @files;
print "대상 파일 ", scalar(@files), "개\n";
for my $f (@files) { my $t = slurp($f); my $n = ($t =~ tr/\n//); printf "  %-70s %6d줄  %8d자\n", basename($f), $n, length($t); }

# ---- 00 문서에서 정의된 ID 수집
my $core = slurp("$D2/00_설계_전제_결정사항.md") // die "00 문서 없음";
my (%def, %cnt);
for my $l (split /\n/, $core) {
  if ($l =~ /^\|\s*((?:FR-[A-Z]-\d{2})|(?:NFR-[A-Z]-\d{2})|(?:CON-\d{2}))\s*\|/) { $def{$1}=1; my ($k)= $1 =~ /^(FR|NFR|CON)/; $cnt{$k}++; }
  elsif ($l =~ /^\|\s*(Q-\d{2})\s*(?:\*\*[^|]*\*\*)?\s*\|/) { $def{$1}=1; $cnt{Q}++; }
  elsif ($l =~ /^\|\s*(ADR-\d{2})\b/) { $def{$1}=1; $cnt{ADR}++; }
  elsif ($l =~ /^\|\s*(D-\d{2})\s*\|/) { $def{$1}=1; $cnt{D}++; }
}
print "\n[00 문서 정의 개수] FR=", ($cnt{FR}//0), " NFR=", ($cnt{NFR}//0), " CON=", ($cnt{CON}//0), " Q=", ($cnt{Q}//0), " ADR=", ($cnt{ADR}//0), " D=", ($cnt{D}//0), "\n";
print "  (기대: FR 44, NFR 25, CON 7, Q 28 이상, ADR 16 이상(행 중복 가능), D 14)\n";

# ---- 링크 / 코드 펜스 / 정의되지 않은 ID
my ($links,$brokenLinks)=(0,0);
print "\n[링크·펜스·ID]\n";
for my $f (@files) {
  my $t = slurp($f); my $dir = dirname($f);
  my $fences = () = $t =~ /^```/mg;
  print "  펜스 홀수: ", basename($f), " ($fences)\n" if $fences % 2;
  my $tt = $t; $tt =~ s/```.*?```//gs;
  while ($tt =~ /\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g) {
    my $l = $1; next if $l =~ m{^(https?:|mailto:|#)};
    my $p = $l; $p =~ s/#.*$//; next if $p eq '';
    $links++;
    my $full = "$dir/$p";
    unless (-e encode('UTF-8',$full)) { $brokenLinks++; print "  깨진 링크: ", basename($f), " -> $l\n"; }
  }
  # ID
  my $n = 0; my %seen;
  for my $l (split /\n/, $t) { $n++;
    while ($l =~ /\b((?:FR-[A-Z]-\d{2})|(?:NFR-[A-Z]-\d{2})|(?:CON-\d{2})|(?:ADR-\d{2}))\b/g) {
      my $id=$1; next if $def{$id} || $seen{$id}++;
      print "  미정의 ID: ", basename($f), ":$n $id\n";
    }
    while ($l =~ /\b(Q-(?:2[9]|[3-9]\d))\b/g) { print "  미정의 Q: ", basename($f), ":$n $1\n"; }
    while ($l =~ /\b(D-(?:1[5-9]|[2-9]\d))\b/g) { print "  미정의 D: ", basename($f), ":$n $1\n"; }
  }
}
print "  링크 검사 ${links}건, 깨짐 ${brokenLinks}건\n";

# ---- 설정 키·비밀 이름 철자
my %okKey = map { $_=>1 } qw(LAW_API_MODE LAW_API_BASE_URL LAW_API_PROXY_URL LAW_API_CA_BUNDLE LAW_API_TIMEOUT_MS LAW_API_RATE_PER_MIN LAW_API_CACHE_TTL_LIST_S LAW_API_CACHE_TTL_TEXT_S LAW_GATEWAY_URL LLM_ENABLED LLM_PROFILE LLM_BASE_URL LLM_MODEL LLM_TIMEOUT_MS LLM_MAX_TOKENS LLM_TEMPERATURE LLM_JSON_MODE LLM_CA_BUNDLE PPS_PUBLIC_PORT PPS_PUBLIC_BASE_URL APP_CONTEXT_PATH PPS_ALLOWED_ORIGINS);
my %unk;
for my $f (@files) {
  my $t = slurp($f); my $n=0;
  for my $l (split /\n/, $t) { $n++;
    while ($l =~ /\b((?:LAW_API|LAW_GATEWAY|LLM|PPS_PUBLIC)_[A-Z0-9_]+)\b/g) { my $k=$1; next if $okKey{$k}; push @{$unk{$k}}, basename($f).":$n"; }
  }
}
print "\n[지시서 3.5 에 없는 설정 키(새로 만든 것일 수 있음 — 문서 간 철자 일치만 확인)]\n";
for my $k (sort keys %unk) { my @w = @{$unk{$k}}; my %f; $f{(split /:/,$_)[0]}++ for @w; print "  $k  (", scalar(@w), "곳: ", join(", ", map {"$_×$f{$_}"} sort keys %f), ")\n"; }

# ---- 낡은 문구
my @stale = (
  '반입 방식이 기본', '반입 방식\(에어갭\)', '법령은 반입 방식', '반입 전용', '에어갭',
  '옵션 B', '화이트리스트 프록시 직접', 'FR-J-06[^\n]*Could', 'Could[^\n]*FR-J-06',
  '클린룸이 기본', '기본 경로는 클린룸', '소스를 받지 못한다', 'Q-01 기본 가정', '경로 H 가 기본',
  '런타임 외부 호출 0', '외부 호출 0', '외부 호출은 없다',
  'pps-egress[^\n]*(만들지 않는다|필요할 때만)', '(만들지 않는다|필요할 때만)[^\n]*pps-egress',
  '6443[^\n]{0,10}고정', '고정[^\n]{0,6}6443',
  '73\s*(개|건|종)', 'NFR 23', 'NFR 24', 'CON 6\b', '기준 24주', '9\.5 FTE', '127~186',
  'rootless 로 고정', 'rootless 만',
);
print "\n[낡은 문구 후보 — 맥락을 읽고 판정(맞는 문맥이면 둔다)]\n";
for my $p (@stale) {
  my @hit;
  for my $f (@files) { my $t = slurp($f); my $n=0; for my $l (split /\n/, $t) { $n++; push @hit, basename($f).":$n" if $l =~ /$p/; } }
  printf "  %-48s %3d곳%s\n", $p, scalar(@hit), (@hit ? "  e.g. ".join(" ", @hit[0..($#hit<3?$#hit:3)]) : "");
}

# ---- 비밀·내부 정보 후보
print "\n[IPv4 후보(허용: 127.0.0.1, 10.89.6x.x 예시, 0.0.0.0, 192.0.2.x/198.51.100.x/203.0.113.x 문서용)]\n";
for my $f (@files) { my $t = slurp($f); my $n=0; for my $l (split /\n/, $t) { $n++;
  while ($l =~ /\b((?:\d{1,3}\.){3}\d{1,3})(?:\/\d+)?\b/g) { my $ip=$1;
    next if $ip =~ /^(127\.0\.0\.1|0\.0\.0\.0|255\.255\.255\.\d+|10\.89\.6\d\.\d+|192\.0\.2\.\d+|198\.51\.100\.\d+|203\.0\.113\.\d+|10\.99\.6\d\.\d+)$/;
    next if $ip =~ /^\d+\.\d+\.\d+\.\d+$/ && $l =~ /(버전|version|Podman|systemd|[Tt]omcat|\bv?\d+\.\d+\.\d+\.\d+)/ && $ip !~ /^(10|172|192)\./;
    print "  ", basename($f), ":$n $ip   | ", substr($l,0,100), "\n";
  } } }
print "\n[비밀 후보]\n";
for my $f (@files) { my $t = slurp($f); my $n=0; for my $l (split /\n/, $t) { $n++;
  if ($l =~ /BEGIN [A-Z ]*PRIVATE KEY/ || $l =~ /(?:api[_-]?key|secret|password|passwd|OC)\s*[:=]\s*["']?(?!<|\$|\{|\*|xxx|your|example|값|비밀)([A-Za-z0-9+\/_\-]{12,})/i) {
    print "  ", basename($f), ":$n | ", substr($l,0,110), "\n";
  } } }
print "\n끝.\n";
