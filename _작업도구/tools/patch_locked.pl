# 사용: perl patch_locked.pl <대상 파일> <패치 파일>
# 패치 형식(여러 블록):  @@OLD <줄바꿈> ...옛 조각... <줄바꿈> @@NEW <줄바꿈> ...새 조각... <줄바꿈> @@END
# 옛 조각은 대상 파일에서 정확히 1번 나와야 한다. 하나라도 실패하면 아무것도 쓰지 않는다.
# apply_patch.pl 과 같은 형식이고, 같은 파일을 여러 에이전트가 동시에 고쳐도 변경이 사라지지 않도록
# 대상 파일 옆 <파일>.lock 에 배타 잠금(flock)을 걸고, 임시 파일에 쓴 뒤 바꿔 넣는다.
use strict; use warnings; use utf8;
use Fcntl qw(:flock);
binmode(STDOUT, ':utf8'); binmode(STDERR, ':utf8');
my ($file, $pf) = @ARGV;
die "사용: perl patch_locked.pl <대상 파일> <패치 파일>\n" unless defined $file && defined $pf;
sub slurp { my ($f)=@_; open(my $h, '<:encoding(UTF-8)', $f) or die "open $f: $!"; local $/; my $t=<$h>; close $h; return $t; }

my $p = slurp($pf); $p =~ s/\r\n/\n/g;
my @blocks;
while ($p =~ /\@\@OLD\n(.*?)\n\@\@NEW\n(.*?)\n\@\@END/gs) { push @blocks, [$1, $2]; }
die "패치 블록이 없음\n" unless @blocks;

open(my $lk, '>>', "$file.lock") or die "lock 파일: $!";
flock($lk, LOCK_EX) or die "flock: $!";

my $t = slurp($file);
my $before = length($t);
my ($i, $fail) = (0, 0);
for my $b (@blocks) {
  $i++;
  my ($old, $new) = @$b;
  my $n = () = $t =~ /\Q$old\E/g;
  if ($n != 1) { print STDERR "블록 $i: 옛 조각이 ${n}번 나타남: ".substr($old,0,70)."\n"; $fail++; next; }
  my $pos = index($t, $old);
  substr($t, $pos, length($old)) = $new;
}
if ($fail) { flock($lk, LOCK_UN); close $lk; die "실패 블록 ${fail}개 — 쓰지 않음\n"; }

my $tmp = "$file.tmp$$";
open(my $o, '>:encoding(UTF-8)', $tmp) or die "tmp: $!";
print $o $t; close $o;
rename($tmp, $file) or do { unlink $tmp; flock($lk, LOCK_UN); close $lk; die "rename: $!\n" };
flock($lk, LOCK_UN); close $lk;
print "적용한 블록: ", scalar(@blocks), " (", $before, " -> ", length($t), "자)\n";
