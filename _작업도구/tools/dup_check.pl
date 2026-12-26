use strict; use warnings; use utf8;
use Encode qw(decode encode);
use File::Basename;
binmode(STDOUT, ":utf8");

# 사용: perl dup_check.pl <02_설계방향 폴더>
# 목적: 작성자가 중간에 끊겨 2차 시도로 같은 변경을 다시 넣었을 때 생기는 중복(같은 절·같은 표 행·같은 문단)을 찾는다.
# 코드 펜스 안의 줄은 제외한다(유닛 파일 첫 줄 "# pps-web.container" 같은 주석이 제목처럼 보이는 것을 막는다).
my $D2 = decode('UTF-8', $ARGV[0] // 'C:/0_dev/03_업종DB관리/02_설계방향');

sub slurp_lines {
  my ($f) = @_;
  open(my $fh, "<:encoding(UTF-8)", encode('UTF-8', $f)) or return ();
  my @l = <$fh>; close $fh; chomp @l; return @l;
}

my @files = (glob(encode('UTF-8', "$D2/*.md")), glob(encode('UTF-8', "$D2/참고자료/*.md")));
@files = map { decode('UTF-8', $_) } sort @files;

my ($totalHead, $totalNum, $totalRow, $totalPara) = (0,0,0,0);
for my $f (@files) {
  my @lines = slurp_lines($f);
  my $in = 0; my $n = 0;
  my (%head, %num, %row, %para);
  for my $l (@lines) {
    $n++;
    if ($l =~ /^\s*```/) { $in = !$in; next; }
    next if $in;
    if ($l =~ /^(#{1,6})\s+(.+?)\s*$/) {
      my ($lv, $t) = (length($1), $2); $t =~ s/\s+/ /g;
      push @{$head{"$lv|$t"}}, $n;
      if ($t =~ /^(?:부록\s*)?([A-Z]?\d+(?:\.\d+)*)[.\s)]/) { push @{$num{"$lv|$1"}}, [$n, $t]; }
      next;
    }
    if ($l =~ /^\|/ && $l !~ /^\|\s*:?-{2,}/ && length($l) > 40) { my $k = $l; $k =~ s/\s+/ /g; push @{$row{$k}}, $n; next; }
    if ($l !~ /^\s*$/ && $l !~ /^\|/ && length($l) > 70) { my $k = $l; $k =~ s/\s+/ /g; push @{$para{$k}}, $n; }
  }
  my @out;
  for my $k (sort { $head{$a}[0] <=> $head{$b}[0] } keys %head) {
    next unless @{$head{$k}} > 1; my ($lv,$t) = split /\|/, $k, 2;
    push @out, sprintf("  [같은 제목 %d회] %s %s  (줄 %s)", scalar @{$head{$k}}, '#' x $lv, substr($t,0,60), join(",", @{$head{$k}})); $totalHead++;
  }
  for my $k (sort { $num{$a}[0][0] <=> $num{$b}[0][0] } keys %num) {
    next unless @{$num{$k}} > 1;
    my %titles; $titles{$_->[1]}++ for @{$num{$k}};
    next if scalar(keys %titles) == 1 && @{$num{$k}} > 1 && 0; # 같은 제목은 위에서 이미 보고
    my ($lv,$no) = split /\|/, $k, 2;
    push @out, sprintf("  [같은 절 번호 %d회] §%s  (줄 %s)  제목: %s", scalar @{$num{$k}}, $no, join(",", map {$_->[0]} @{$num{$k}}), join(" / ", map { substr($_,0,34) } sort keys %titles)); $totalNum++;
  }
  my $rc = 0;
  for my $k (sort { $row{$a}[0] <=> $row{$b}[0] } keys %row) {
    next unless @{$row{$k}} > 1; $rc++; $totalRow++;
    push @out, sprintf("  [같은 표 행 %d회] 줄 %s | %s", scalar @{$row{$k}}, join(",", @{$row{$k}}), substr($k,0,70)) if $rc <= 12;
  }
  push @out, "  … 같은 표 행 총 $rc 건 중 12건만 표시" if $rc > 12;
  my $pc = 0;
  for my $k (sort { $para{$a}[0] <=> $para{$b}[0] } keys %para) {
    next unless @{$para{$k}} > 1; $pc++; $totalPara++;
    push @out, sprintf("  [같은 문단 %d회] 줄 %s | %s", scalar @{$para{$k}}, join(",", @{$para{$k}}), substr($k,0,70)) if $pc <= 12;
  }
  push @out, "  … 같은 문단 총 $pc 건 중 12건만 표시" if $pc > 12;
  print basename($f), ": ", (@out ? scalar(@out)." 줄\n".join("\n",@out) : "중복 없음"), "\n";
}
print "\n합계: 같은 제목 $totalHead · 같은 절 번호 $totalNum · 같은 표 행 $totalRow · 같은 문단 $totalPara (후보이므로 문맥을 읽고 판정; 표 머리·반복 안내문은 정상일 수 있다)\n";
