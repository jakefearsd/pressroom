import { Diff } from '../../../src/admin/components/Diff';
import { lineDiff } from '../../../src/admin/lib/lineDiff';
import { renderInApp } from '../support';

describe('Diff', () => {
  it('tints a changed line whose own text starts with -- or ++', () => {
    const { container } = renderInApp(<Diff text={lineDiff('keep\n-- note', 'keep\n++x')} />);
    expect(container.querySelector('.diff-removed')).toHaveTextContent('--- note');
    expect(container.querySelector('.diff-added')).toHaveTextContent('+++x');
  });

  it('leaves the file header lines before the first hunk untinted', () => {
    const { container } = renderInApp(<Diff text={'--- a/x\n+++ b/x\n@@\n-old\n+new'} />);
    expect(container.querySelectorAll('.diff-removed')).toHaveLength(1);
    expect(container.querySelectorAll('.diff-added')).toHaveLength(1);
    expect(container.querySelectorAll('.diff-same')).toHaveLength(3);
  });

  it('treats every line as content when headers is off (a removed --- line stays a removal)', () => {
    const { container } = renderInApp(<Diff headers={false} text={'--- a\n+++ b\n@@\n-old'} />);
    expect(container.querySelectorAll('.diff-removed')).toHaveLength(2);
    expect(container.querySelectorAll('.diff-added')).toHaveLength(1);
  });
});
